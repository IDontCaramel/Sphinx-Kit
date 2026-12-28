package net.caramel.sk.modules.towns;

import net.caramel.sk.core.SavedDataFiles;
import net.caramel.sk.core.SettingsFormat;
import net.caramel.sk.core.SkModule;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.UUID;

/** Player towns with an owner. A new town has an hour to reach its minimum size. */
public final class TownsModule implements SkModule<TownsSettings> {
	private static final Logger LOGGER = LoggerFactory.getLogger("sphinx-kit/towns");
	private static final int CHECK_TICKS = 20;

	private static volatile TownsSettings settings = TownsSettings.FORMAT.defaults();
	private static volatile MinecraftServer server;

	static TownsSettings settings() {
		return settings;
	}

	@Override
	public String id() {
		return "towns";
	}

	@Override
	public String name() {
		return "Towns";
	}

	@Override
	public SettingsFormat<TownsSettings> format() {
		return TownsSettings.FORMAT;
	}

	@Override
	public void enable(TownsSettings settings) {
		apply(settings);
		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> TownCommands.register(dispatcher));
		ServerLifecycleEvents.SERVER_STARTED.register(started -> {
			if (SavedDataFiles.verifyReadable(started, TownStorage.TYPE)) server = started;
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
			server = null;
			TownStorage.clearCache();
			TownCommands.clearPending();
		});
		ServerTickEvents.END_SERVER_TICK.register(running -> {
			if (running.getTickCount() % CHECK_TICKS == 0) expireTowns(running);
		});
	}

	@Override
	public void apply(TownsSettings settings) {
		TownsModule.settings = settings;
	}

	@Override
	public List<String> status() {
		MinecraftServer current = server;
		if (current == null) return List.of("server not running");
		List<Town> towns = TownStorage.find(current).map(storage -> List.copyOf(storage.towns())).orElse(List.of());
		long forming = towns.stream().filter(town -> town.deadline().isPresent()).count();
		return List.of("towns: " + towns.size() + ", forming: " + forming);
	}

	private static void expireTowns(MinecraftServer running) {
		TownStorage storage = TownStorage.findDirect(running);
		if (storage == null || !storage.hasForming()) return;
		long now = System.currentTimeMillis();
		if (now < storage.earliestDeadline()) return;
		int minPlayers = settings.minPlayers();
		for (Town town : storage.expire(now, minPlayers)) {
			LOGGER.info("Disbanded town {}: it did not reach {} players within 1 hour", town.name(), minPlayers);
			String message = "The town " + town.name() + " was disbanded because it did not reach " + minPlayers + " players within 1 hour.";
			town.members().keySet().forEach(id -> tell(running, id, message));
		}
	}

	/** Messages the player if they are online. */
	static void tell(MinecraftServer running, UUID id, String message) {
		ServerPlayer player = running.getPlayerList().getPlayer(id);
		if (player != null) player.sendSystemMessage(Component.literal(message));
	}
}
