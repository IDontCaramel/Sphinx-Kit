package net.caramel.sk.modules.soulbook;

import net.caramel.sk.core.SavedDataFiles;
import net.caramel.sk.core.SettingsFormat;
import net.caramel.sk.core.SkModule;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Set;

/** Signed books named "soulbook" or "soul book" that burn, drown or follow the player who signed them. Each player can have one. */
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
		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> SoulbookCommands.register(dispatcher));
		ServerLifecycleEvents.SERVER_STARTED.register(started -> {
			if (SavedDataFiles.verifyReadable(started, SoulbookClaims.TYPE)) {
				server = started;
				SoulbookClaims.get(started);
				SoulCurses.get(started);
			}
		});
		ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
			// Whoever picks a book up leaves an empty stack behind, so a full one means the book is gone.
			if (entity instanceof ItemEntity item) {
				ItemStack stack = item.getItem();
				if (stack.is(Items.WRITTEN_BOOK) && item.getRemovalReason() != null && item.getRemovalReason().shouldDestroy()) {
					SoulbookClaims.get(level.getServer()).releaseDestroyed(stack);
				}
			}
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
			server = null;
			SoulbookClaims.clearCache();
			SoulCurses.clearCache();
		});
		ServerTickEvents.END_SERVER_TICK.register(ticked -> {
			if (SoulCurses.hasActiveCurses()) SoulCurses.get(ticked).tick(ticked);
		});
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (SoulCurses.hasActiveCurses() && entity instanceof ServerPlayer player) {
				SoulCurses.get(player.level().getServer()).lift(player.getUUID());
			}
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
