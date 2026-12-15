package net.caramel.sphinx.modules.locksmith;

import com.fasterxml.jackson.databind.JsonNode;
import net.caramel.sphinx.core.SphinxModule;
import net.caramel.sphinx.core.TomlFiles;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;

/** Player shops in vanilla chests, formerly the Locksmith (SafeSale) mod. */
public final class LocksmithModule implements SphinxModule {
	public static final Logger LOGGER = LoggerFactory.getLogger("sphinx/locksmith");
	/** Namespace of the world data and of the tag on prepared chests, kept from Locksmith. */
	public static final String DATA_NAMESPACE = "locksmith";
	private static final int DEFAULT_SPAWN_RADIUS = 100;

	private static volatile boolean active;
	private static volatile int defaultSpawnRadius = DEFAULT_SPAWN_RADIUS;
	private static volatile MinecraftServer server;
	private Path settingsFile;

	/** False when the module is switched off: no new shops or purchases, but shop chests stay protected. */
	public static boolean isActive() {
		return active;
	}

	/** Spawn radius for worlds that have no saved region settings yet. */
	static int defaultSpawnRadius() {
		return defaultSpawnRadius;
	}

	static Identifier dataId(String path) {
		return Identifier.fromNamespaceAndPath(DATA_NAMESPACE, path);
	}

	@Override
	public String id() {
		return "locksmith";
	}

	@Override
	public void enable(Path configDir) throws IOException {
		settingsFile = configDir.resolve("locksmith.toml");
		if (Files.notExists(settingsFile)) {
			Files.createDirectories(configDir);
			Files.writeString(settingsFile, """
					# Locksmith shop settings. Run /sphinx reload after editing.
					# Shop and region records are saved with the world, not here.

					[shops]
					# Shops may be placed within this many blocks of world spawn, in worlds where no
					# spawn radius was saved yet with /locksmith region spawnradius.
					default_spawn_radius = 100
					""");
		}
		defaultSpawnRadius = readSettings(settingsFile);
		LocksmithCommands.register();
		ShopEvents.register();
		RegionPreview.register();
		trackServer();
		active = true;
	}

	@Override
	public void disabled(Path configDir) {
		ShopEvents.registerProtectionOnly();
		trackServer();
	}

	@Override
	public String reload() throws IOException {
		defaultSpawnRadius = readSettings(settingsFile);
		return "ok";
	}

	@Override
	public List<String> status() {
		MinecraftServer current = server;
		if (current == null) return List.of("server not running");
		int shops = ShopStorage.find(current).map(ShopStorage::size).orElse(0);
		String regions = RegionStorage.find(current)
				.map(storage -> "regions: " + storage.regions().size() + ", enforcement: " + storage.isEnforced()
						+ ", spawn radius: " + storage.spawnRadius())
				.orElse("regions: 0, enforcement: true, spawn radius: " + defaultSpawnRadius);
		return List.of("shops: " + shops, regions);
	}

	static int readSettings(Path file) throws IOException {
		JsonNode root;
		try {
			root = TomlFiles.parse(Files.readString(file));
		} catch (IOException e) {
			throw new IOException("locksmith.toml: " + e.getMessage(), e);
		}
		for (Iterator<String> names = root.fieldNames(); names.hasNext(); ) {
			String name = names.next();
			if (!name.equals("shops")) throw new IOException("locksmith.toml: unknown section [" + name + "]");
		}
		JsonNode shops = root.path("shops");
		if (!shops.isMissingNode() && !shops.isObject()) throw new IOException("locksmith.toml: shops must be a table");
		for (Iterator<String> names = shops.fieldNames(); names.hasNext(); ) {
			String name = names.next();
			if (!name.equals("default_spawn_radius")) throw new IOException("locksmith.toml: unknown setting shops." + name);
		}
		JsonNode radius = shops.path("default_spawn_radius");
		if (radius.isMissingNode()) return DEFAULT_SPAWN_RADIUS;
		if (!radius.canConvertToInt() || !radius.isIntegralNumber() || radius.intValue() < 0) {
			throw new IOException("locksmith.toml: shops.default_spawn_radius must be a whole number of at least 0");
		}
		return radius.intValue();
	}

	private static void trackServer() {
		ServerLifecycleEvents.SERVER_STARTED.register(started -> {
			if (!verifyReadable(started, ShopStorage.TYPE) || !verifyReadable(started, RegionStorage.TYPE)) return;
			server = started;
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> server = null);
	}

	/**
	 * Minecraft replaces saved data it cannot read with an empty copy and writes that over the file.
	 * For shops that would drop every shop's protection, so stop the server before anything is saved.
	 */
	private static boolean verifyReadable(MinecraftServer started, SavedDataType<?> type) {
		Path file = type.id().withSuffix(".dat").resolveAgainst(started.getWorldPath(LevelResource.DATA));
		if (Files.notExists(file) || started.getDataStorage().get(type) != null) return true;
		LOGGER.error("Could not read {}. Sphinx Kit stops the server so the shop data is not overwritten. "
				+ "Restore the file from a backup, or move it away to start without it.", file);
		started.halt(false);
		return false;
	}
}
