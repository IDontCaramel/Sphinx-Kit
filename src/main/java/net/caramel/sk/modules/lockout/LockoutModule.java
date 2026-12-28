package net.caramel.sk.modules.lockout;

import net.caramel.sk.SphinxKit;
import net.caramel.sk.core.SavedDataFiles;
import net.caramel.sk.core.SettingsFormat;
import net.caramel.sk.core.SkModule;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelResource;

import java.util.List;
import java.util.Set;

public final class LockoutModule implements SkModule<LockoutModule.Settings> {
	public record Settings() {
	}

	private static final SettingsFormat<Settings> FORMAT = new SettingsFormat<>(table -> {
		table.allowOnly(Set.of());
		return new Settings();
	}, (settings, table) -> {
	}, List.of());

	private static LockoutStorage storage;
	private static LockoutLog log;

	@Override
	public String id() {
		return "lockout";
	}

	@Override
	public String name() {
		return "Lockout";
	}

	@Override
	public SettingsFormat<Settings> format() {
		return FORMAT;
	}

	@Override
	public void enable(Settings settings) {
		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> LockoutCommands.register(dispatcher));
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			if (!SavedDataFiles.verifyReadable(server, LockoutStorage.TYPE)) return;
			storage = LockoutStorage.get(server);
			log = new LockoutLog(server.getWorldPath(LevelResource.DATA).resolve(SphinxKit.MOD_ID));
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			storage = null;
			if (log != null) log.close();
			log = null;
		});
	}

	@Override
	public void apply(Settings settings) {
	}

	@Override
	public List<String> status() {
		return storage == null ? List.of() : List.of(LockoutCommands.summary(storage));
	}

	static LockoutLog log() {
		return log;
	}

	/** Check the whole vehicle before it moves, so riding a mob or boat cannot bypass a lock. */
	public static boolean blocks(Entity traveler, ResourceKey<Level> destination) {
		if (storage == null || !storage.isLocked(destination) || traveler.level().dimension() == destination) return false;
		return checkTree(traveler, destination);
	}

	private static boolean checkTree(Entity entity, ResourceKey<Level> destination) {
		boolean denied = false;
		if (entity instanceof ServerPlayer player && !storage.bypasses(player.getUUID())) {
			notifyBlocked(player, destination);
			denied = true;
		}
		if (entity.isVehicle()) {
			for (Entity passenger : entity.getPassengers()) {
				if (checkTree(passenger, destination)) denied = true;
			}
		}
		return denied;
	}

	private static void notifyBlocked(ServerPlayer player, ResourceKey<Level> destination) {
		String id = destination.identifier().toString();
		player.sendSystemMessage(Component.literal("Portal travel to " + id + " is locked."));
		log.record(player.getGameProfile().name(), id);
	}

	/** The first End exit sends the player straight to the credits, skipping normal portal processing. */
	public static boolean allowCredits(ServerPlayer player) {
		if (storage == null || !storage.hasAnyLocked() || storage.bypasses(player.getUUID())
				|| (!storage.isLocked(Level.OVERWORLD) && !storage.isLocked(Level.NETHER))) return true;
		ResourceKey<Level> destination = player.level().getServer().findRespawnDimension().dimension();
		var spawn = player.getRespawnConfig();
		if (spawn != null && spawn.respawnData().dimension() != destination) {
			// A missing or obstructed anchor falls back to world spawn. Check it without consuming a charge.
			destination = player.findRespawnPositionAndUseSpawnBlock(false, TeleportTransition.DO_NOTHING).newLevel().dimension();
		}
		if (destination == Level.END || !storage.isLocked(destination)) return true;
		// Like normal portals, wait for the player to step out before registering another attempt.
		if (!player.isOnPortalCooldown()) notifyBlocked(player, destination);
		player.setPortalCooldown();
		return false;
	}
}
