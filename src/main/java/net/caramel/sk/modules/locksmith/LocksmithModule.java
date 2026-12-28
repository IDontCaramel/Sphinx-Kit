package net.caramel.sk.modules.locksmith;

import net.caramel.sk.core.SavedDataFiles;
import net.caramel.sk.core.SettingsFormat;
import net.caramel.sk.core.SkModule;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/** Player shops in vanilla chests, formerly the Locksmith (SafeSale) mod. */
public final class LocksmithModule implements SkModule<LocksmithSettings> {
	public static final Logger LOGGER = LoggerFactory.getLogger("sphinx-kit/locksmith");
	/** Namespace of the world data and of the tag on prepared chests, kept from Locksmith. */
	public static final String DATA_NAMESPACE = "locksmith";

	private static volatile boolean active;
	private static volatile int defaultSpawnRadius = LocksmithSettings.FORMAT.defaults().defaultSpawnRadius();
	private static volatile MinecraftServer server;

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
	public String name() {
		return "Locksmith";
	}

	@Override
	public SettingsFormat<LocksmithSettings> format() {
		return LocksmithSettings.FORMAT;
	}

	@Override
	public void enable(LocksmithSettings settings) {
		apply(settings);
		LocksmithCommands.register();
		ShopEvents.register();
		RegionPreview.register();
		trackServer();
		active = true;
	}

	@Override
	public void disabled() {
		ShopEvents.registerProtectionOnly();
		trackServer();
	}

	@Override
	public void apply(LocksmithSettings settings) {
		defaultSpawnRadius = settings.defaultSpawnRadius();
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

	private static void trackServer() {
		ServerLifecycleEvents.SERVER_STARTED.register(started -> {
			if (!SavedDataFiles.verifyReadable(started, ShopStorage.TYPE) || !SavedDataFiles.verifyReadable(started, RegionStorage.TYPE)) return;
			server = started;
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
			server = null;
			ShopStorage.clearCache();
		});
	}
}
