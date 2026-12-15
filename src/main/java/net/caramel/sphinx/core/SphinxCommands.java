package net.caramel.sphinx.core;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

import static net.minecraft.commands.Commands.literal;

/** {@code /sphinx}: overview, module states, status and reload. */
public final class SphinxCommands {
	private static final Logger LOGGER = LoggerFactory.getLogger("sphinx");

	private static Path configFile;
	/** Module switches as last read from sphinx.toml, which apply at the next restart. */
	private static volatile Map<String, Boolean> savedSwitches = Map.of();
	private static volatile String configError;

	private SphinxCommands() {
	}

	public static void register(Path file, Map<String, Boolean> switches) {
		configFile = file;
		savedSwitches = switches;
		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> register(dispatcher));
	}

	private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("sphinx")
				.requires(Permissions.ADMIN.require())
				.executes(context -> reply(context.getSource(), overview()))
				.then(literal("modules").executes(context -> reply(context.getSource(), modules())))
				.then(literal("status").executes(context -> reply(context.getSource(), status())))
				.then(literal("reload").executes(context -> reload(context.getSource()))));
	}

	private static List<String> overview() {
		List<String> lines = new ArrayList<>();
		lines.add("Sphinx Kit " + net.caramel.sphinx.SphinxKit.version());
		for (ModuleRegistry.Entry entry : ModuleRegistry.entries()) {
			lines.add("  " + entry.id() + ": " + describe(entry));
		}
		lines.add("Commands: /sphinx modules, /sphinx status, /sphinx reload");
		return lines;
	}

	private static List<String> modules() {
		List<String> lines = new ArrayList<>();
		for (ModuleRegistry.Entry entry : ModuleRegistry.entries()) {
			lines.add(entry.id() + ": " + describe(entry));
		}
		return lines;
	}

	private static String describe(ModuleRegistry.Entry entry) {
		String state = entry.state().name().toLowerCase();
		boolean running = entry.state() != ModuleRegistry.State.DISABLED;
		Boolean saved = savedSwitches.get(entry.id());
		if (saved != null && saved != running) {
			state += " (" + (saved ? "enabled" : "disabled") + " after restart)";
		}
		return state;
	}

	private static List<String> status() {
		List<String> lines = new ArrayList<>();
		if (configError != null) lines.add("sphinx.toml: " + configError + " (using the last valid settings)");
		for (ModuleRegistry.Entry entry : ModuleRegistry.entries()) {
			lines.add(entry.id() + ": " + describe(entry));
			if (entry.error() != null) lines.add("  error: " + entry.error());
			if (entry.state() == ModuleRegistry.State.DISABLED) continue;
			try {
				entry.module().status().forEach(line -> lines.add("  " + line));
			} catch (RuntimeException e) {
				lines.add("  status unavailable: " + e.getMessage());
			}
		}
		return lines;
	}

	private static int reload(CommandSourceStack source) {
		source.sendSuccess(() -> Component.literal("Reloading Sphinx Kit..."), true);
		MinecraftServer server = source.getServer();
		// Module reloads may wait on Discord or the disk, so keep them off the server thread.
		CompletableFuture.supplyAsync(SphinxCommands::reloadAll, Executors.newVirtualThreadPerTaskExecutor())
				.whenComplete((lines, error) -> server.execute(() -> {
					if (error != null) {
						LOGGER.error("Reloading Sphinx Kit failed", error);
						source.sendFailure(Component.literal("Reloading Sphinx Kit failed, see the server log."));
						return;
					}
					lines.forEach(line -> source.sendSuccess(() -> Component.literal(line), true));
				}));
		return 1;
	}

	private static List<String> reloadAll() {
		List<String> lines = new ArrayList<>();
		try {
			savedSwitches = SphinxConfig.load(configFile, ModuleRegistry.ids());
			configError = null;
			lines.add("sphinx.toml: ok");
		} catch (Exception e) {
			configError = e.getMessage();
			LOGGER.error("Invalid {}: {}", configFile, e.getMessage());
			lines.add("sphinx.toml: " + e.getMessage() + ", kept the last valid settings");
		}
		for (ModuleRegistry.Entry entry : ModuleRegistry.entries()) {
			if (entry.state() != ModuleRegistry.State.ENABLED) {
				lines.add(entry.id() + ": " + describe(entry));
				continue;
			}
			try {
				lines.add(entry.id() + ": " + entry.module().reload());
			} catch (Exception e) {
				LOGGER.error("Reloading {} failed: {}", entry.id(), e.getMessage());
				lines.add(entry.id() + ": " + e.getMessage() + ", kept the last valid settings");
			}
		}
		return lines;
	}

	private static int reply(CommandSourceStack source, List<String> lines) {
		lines.forEach(line -> source.sendSuccess(() -> Component.literal(line), false));
		return 1;
	}
}
