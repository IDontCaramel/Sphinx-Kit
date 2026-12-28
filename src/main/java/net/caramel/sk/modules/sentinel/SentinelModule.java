package net.caramel.sk.modules.sentinel;

import net.caramel.sk.core.ConfigStore;
import net.caramel.sk.core.SettingsFormat;
import net.caramel.sk.core.SkConfig;
import net.caramel.sk.core.SkModule;
import net.caramel.sk.core.TomlEdit;
import net.caramel.sk.modules.sentinel.ban.BanManager;
import net.caramel.sk.modules.sentinel.compat.LuckPermsCompat;
import net.caramel.sk.modules.sentinel.config.IdSetting;
import net.caramel.sk.modules.sentinel.config.SentinelConfig;
import net.caramel.sk.modules.sentinel.data.SentinelData;
import net.caramel.sk.modules.sentinel.discord.DiscordBot;
import net.caramel.sk.modules.sentinel.discord.SettingsCommand;
import net.caramel.sk.modules.sentinel.discord.WhitelistListener;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Discord whitelisting, account links and timed bans, formerly the Sentinel mod. */
public final class SentinelModule implements SkModule<SentinelConfig> {
	public static final Logger LOGGER = LoggerFactory.getLogger("sphinx-kit/sentinel");
	/** For blocking work (Mojang lookups, Discord requests) that must not run on the server thread. */
	public static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();
	/** Runs database work for the server thread one task at a time, in the order it was handed in. Created only when enabled. */
	private static volatile ExecutorService database;

	/** Kept where Sentinel stored it, so linked accounts and bans carry over without moving files. */
	private static final Path DATA_FILE = FabricLoader.getInstance().getConfigDir().resolve("sentinel/sentinel.db");

	/** The running settings, with the {@code SENTINEL_TOKEN} override applied. Never written to a file. */
	private static volatile SentinelConfig config = new SentinelConfig();
	private static volatile MinecraftServer server;
	private static volatile DiscordBot bot;
	/** Held while starting or stopping the bot, so a reload can't race with the server stopping. */
	private static final Object BOT_LOCK = new Object();
	private static final SentinelData data = new SentinelData(DATA_FILE);
	private static final BanManager bans = new BanManager();
	private static final WhitelistListener whitelist = new WhitelistListener();
	private static final boolean LUCKPERMS = FabricLoader.getInstance().isModLoaded("luckperms");
	/** Only used on the server thread. */
	private static int ticksSinceCheck;

	public static SentinelConfig config() { return config; }
	public static SentinelData data() { return data; }
	public static BanManager bans() { return bans; }
	/** Null while the server is not running. */
	public static MinecraftServer server() { return server; }
	/** Null when Discord is disabled or failed to start. */
	public static DiscordBot bot() { return bot; }

	/**
	 * Runs database work on the database thread, so the server thread never waits on SQLite.
	 * Fails once the server has stopped.
	 */
	public static <T> CompletableFuture<T> database(Supplier<T> task) {
		ExecutorService exec = database;
		if (exec == null) return CompletableFuture.failedFuture(new IllegalStateException("the server has stopped"));
		try {
			return CompletableFuture.supplyAsync(task, exec);
		} catch (RejectedExecutionException e) {
			return CompletableFuture.failedFuture(new IllegalStateException("the server has stopped", e));
		}
	}

	public static CompletableFuture<Void> database(Runnable task) {
		return database(() -> {
			task.run();
			return null;
		});
	}

	/**
	 * Runs the task on the server thread, or drops it once the server is stopping.
	 * Unlike {@link MinecraftServer#execute}, never runs it on the calling thread after the server stopped.
	 */
	public static void onServerThread(Runnable task) {
		MinecraftServer current = server;
		if (current == null) return;
		current.execute(() -> {
			if (server == current) task.run();
		});
	}

	@Override
	public String id() {
		return "sentinel";
	}

	@Override
	public String name() {
		return "Sentinel";
	}

	@Override
	public SettingsFormat<SentinelConfig> format() {
		return SentinelConfig.FORMAT;
	}

	/** As before the shared file: invalid settings start Sentinel with its defaults, which keep Discord off. */
	@Override
	public SentinelConfig startupFallback() {
		LOGGER.error("Discord features are off until {} is fixed and reloaded", SkConfig.SHOWN);
		return new SentinelConfig();
	}

	@Override
	public void enable(SentinelConfig settings) throws Exception {
		apply(settings);
		try {
			data.open();
		} catch (Exception e) {
			throw new IllegalStateException("could not open the database " + DATA_FILE + ": " + e.getMessage(), e);
		}
		database = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("sentinel-database").daemon().factory());

		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) ->
				SentinelCommands.register(dispatcher));

		ServerLifecycleEvents.SERVER_STARTED.register(s -> {
			// LuckPerms registers its API while the server is starting, so it is ready here.
			if (LUCKPERMS) LuckPermsCompat.enable(s);
			synchronized (BOT_LOCK) {
				server = s;
				startBot();
			}
			if (config.features.bans) bans.checkExpired(s);
		});
		ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
			synchronized (BOT_LOCK) {
				server = null;
				stopBot();
			}
			if (LUCKPERMS) LuckPermsCompat.disable();
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
			// Let queued work finish before the database closes under it.
			whitelist.awaitIdle(Duration.ofSeconds(5));
			ExecutorService exec = database;
			if (exec != null) {
				exec.shutdown();
				try {
					if (!exec.awaitTermination(5, TimeUnit.SECONDS)) {
						LOGGER.warn("Database work did not finish in time, closing the database anyway");
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
			data.close();
		});

		ServerTickEvents.END_SERVER_TICK.register(s -> {
			// Compared with the current setting each tick, so a reload applies a new interval right away.
			if (!config.features.bans || ++ticksSinceCheck < config.bans.expiryCheckInterval * 20) return;
			ticksSinceCheck = 0;
			bans.checkExpired(s);
		});

		ServerPlayConnectionEvents.JOIN.register((handler, sender, s) -> {
			var player = handler.getPlayer().nameAndId();
			database(() -> data.updateName(player.id(), player.name())).exceptionally(e -> {
				LOGGER.warn("Could not update the stored name of {}", player.name(), e);
				return null;
			});
		});
	}

	@Override
	public void apply(SentinelConfig settings) {
		config = settings.withEnvironmentToken();
	}

	/** Reconnects to Discord with the settings just applied. */
	@Override
	public String reloaded() {
		return reconnect();
	}

	@Override
	public List<String> status() {
		SentinelConfig current = config;
		DiscordBot currentBot = bot;
		String discord = !current.features.discord ? "off"
				: currentBot == null ? "not connected" : currentBot.status();
		return List.of(
				"discord: " + discord,
				"features: discord=" + current.features.discord + ", whitelist=" + current.features.whitelist
						+ ", bans=" + current.features.bans,
				"database: " + (data.isOpen() ? "open" : "closed"));
	}

	/**
	 * Re-reads Sentinel's settings and reconnects to Discord. Returns a short status for the command.
	 * Blocks while the old connection shuts down, so call it off the server thread.
	 */
	static String reloadFromCommand() {
		return ConfigStore.current().reload("sentinel");
	}

	private static String reconnect() {
		synchronized (BOT_LOCK) {
			if (server == null) return "The server is stopping, Discord was not reconnected.";
			stopBot();
			startBot();
			if (config.features.bans) onServerThread(() -> bans.checkExpired(server));
			if (!config.features.discord) return "Sentinel reloaded, Discord is turned off.";
			return bot != null ? "Sentinel reloaded." : "Sentinel reloaded, but Discord is not connected. See the server log.";
		}
	}

	/**
	 * Saves a channel or role ID to sphinx-kit.toml and applies it right away.
	 * The Discord connection stays up, since only IDs change. On failure the file and the
	 * running config are left as they were.
	 */
	public static void setId(IdSetting setting, String value) throws IOException {
		if (!value.matches("\\d*")) throw new IllegalArgumentException("not a Discord ID");
		String error = ConfigStore.current().edit("sentinel",
				section -> List.of(new TomlEdit.Put(List.of("sentinel", setting.section), setting.key, value)));
		if (error != null) throw new IOException(error);
		if (!setting.get(config).equals(value)) {
			throw new IOException("could not update sentinel." + setting.path() + " in " + SkConfig.SHOWN + ", see the server log");
		}
	}

	/** Call while holding {@link #BOT_LOCK}. */
	private static void startBot() {
		if (!config.features.discord) {
			LOGGER.info("Discord is turned off in {}", SkConfig.SHOWN);
			return;
		}
		if (config.discord.token.isBlank() || config.discord.guildId.isBlank()) {
			LOGGER.warn("Discord token or guild ID not set in {}, Discord features are off", SkConfig.SHOWN);
			return;
		}
		try {
			bot = DiscordBot.start(config, whitelist, new SettingsCommand());
			LOGGER.info("Connecting to Discord");
		} catch (Exception e) {
			LOGGER.error("Could not start the Discord bot: {}", e.getMessage());
			bot = null;
		}
	}

	/** Call while holding {@link #BOT_LOCK}. */
	private static void stopBot() {
		DiscordBot current = bot;
		bot = null;
		if (current != null) current.shutdown();
	}
}
