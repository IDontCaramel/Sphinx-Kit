package net.caramel.sk.modules.totem;

import net.caramel.sk.core.ConfigStore;
import net.caramel.sk.core.SettingsFormat;
import net.caramel.sk.core.SkModule;
import net.caramel.sk.core.TomlEdit;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

import java.util.List;

/** Makes players wait between totem uses. A totem held during the wait does not save its holder and is not used up. */
public final class TotemModule implements SkModule<TotemSettings> {
	private static final String ID = "totem";

	/** Null while the module is off, so the hook passes through. */
	private static volatile TotemSettings settings;
	private static volatile MinecraftServer server;
	/** Used on the server thread only. */
	private static final TotemCooldowns COOLDOWNS = new TotemCooldowns();

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String name() {
		return "Totem";
	}

	@Override
	public SettingsFormat<TotemSettings> format() {
		return TotemSettings.FORMAT;
	}

	@Override
	public void enable(TotemSettings initial) {
		settings = initial;
		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> TotemCommands.register(dispatcher));
		ServerLifecycleEvents.SERVER_STARTED.register(started -> server = started);
		ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
			server = null;
			COOLDOWNS.clear();
		});
		ServerPlayerEvents.JOIN.register(TotemModule::showCooldown);
		ServerPlayerEvents.AFTER_RESPAWN.register((before, after, alive) -> showCooldown(after));
		// The client forgets item cooldowns when it enters another dimension.
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> showCooldown(player));
	}

	@Override
	public void apply(TotemSettings changed) {
		settings = changed;
		MinecraftServer running = server;
		if (running == null) return;
		running.execute(() -> {
			// A stopping server runs tasks on the calling thread, which may be a reload's.
			if (running.isSameThread()) running.getPlayerList().getPlayers().forEach(TotemModule::showCooldown);
		});
	}

	@Override
	public List<String> status() {
		TotemSettings current = settings;
		return current == null ? List.of() : List.of(describe(current.cooldown()));
	}

	static int cooldown() {
		return settings.cooldown();
	}

	/** Saves the cooldown to the settings file and applies it. Returns null on success, or why nothing changed. */
	static String setCooldown(int seconds) {
		return ConfigStore.current().edit(ID, section -> List.of(new TomlEdit.Put(List.of(ID), TotemSettings.COOLDOWN_KEY, seconds)));
	}

	static String describe(int seconds) {
		return "totem cooldown: " + (seconds == 0 ? "none" : seconds + (seconds == 1 ? " second" : " seconds"));
	}

	public static boolean onCooldown(ServerPlayer player) {
		return remaining(player) > 0;
	}

	public static void used(ServerPlayer player) {
		if (settings == null) return;
		COOLDOWNS.used(player.getUUID(), player.level().getServer().getTickCount());
		showCooldown(player);
	}

	private static long remaining(ServerPlayer player) {
		TotemSettings current = settings;
		return current == null ? 0 : COOLDOWNS.remaining(player.getUUID(), player.level().getServer().getTickCount(), current.cooldown());
	}

	/** Draws the wait over the player's totems with vanilla's item cooldown, which only the client's display relies on. */
	private static void showCooldown(ServerPlayer player) {
		Identifier totem = BuiltInRegistries.ITEM.getKey(Items.TOTEM_OF_UNDYING);
		long remaining = remaining(player);
		// Vanilla adds the length to its own tick count, so leave room for that.
		if (remaining > 0) player.getCooldowns().addCooldown(totem, (int) Math.min(remaining, Integer.MAX_VALUE / 2));
		else if (player.getCooldowns().isOnCooldown(Items.TOTEM_OF_UNDYING.getDefaultInstance())) player.getCooldowns().removeCooldown(totem);
	}
}
