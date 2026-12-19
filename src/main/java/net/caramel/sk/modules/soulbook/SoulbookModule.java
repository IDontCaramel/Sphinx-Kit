package net.caramel.sk.modules.soulbook;

import net.caramel.sk.core.SettingsFormat;
import net.caramel.sk.core.SkModule;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Set;

/** Signed books named "soulbook" that burn, drown or follow the player who signed them. */
public final class SoulbookModule implements SkModule<SoulbookModule.Settings> {
	/** The module has nothing to set beyond its {@code enabled} switch. */
	public record Settings() {
	}

	private static final SettingsFormat<Settings> FORMAT = new SettingsFormat<>(table -> {
		table.allowOnly(Set.of());
		return new Settings();
	}, (settings, table) -> {
	}, List.of());

	private static volatile boolean enabled;
	private static volatile MinecraftServer server;

	/** False while the module is off, so every hook passes through. */
	public static boolean isEnabled() {
		return enabled;
	}

	@Override
	public String id() {
		return "soulbook";
	}

	@Override
	public String name() {
		return "Soulbook";
	}

	@Override
	public SettingsFormat<Settings> format() {
		return FORMAT;
	}

	@Override
	public void enable(Settings settings) {
		enabled = true;
		ServerLifecycleEvents.SERVER_STARTED.register(started -> server = started);
		ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> server = null);
		ServerTickEvents.END_SERVER_TICK.register(ticked -> SoulCurses.get(ticked).tick(ticked));
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) SoulCurses.get(player.level().getServer()).lift(player.getUUID());
		});
	}

	@Override
	public void apply(Settings settings) {
	}

	@Override
	public List<String> status() {
		MinecraftServer running = server;
		return running == null ? List.of() : List.of("active soul curses: " + SoulCurses.get(running).size());
	}
}
