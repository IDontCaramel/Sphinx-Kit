package net.caramel.sk.core;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static net.minecraft.commands.Commands.literal;

/** {@code /sphinx-kit}: overview, module states, status and reload. */
public final class SkCommands {
	private static final Logger LOGGER = LoggerFactory.getLogger("sphinx-kit");

	/** Runs settings reads and reloads, which may wait on the disk or Discord, away from the server thread. */
	private static final ExecutorService SETTINGS = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("sphinx-kit-settings-", 0).factory());

	private static ConfigStore store;

	private SkCommands() {
	}

	public static void register(ConfigStore settings) {
		store = settings;
		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> register(dispatcher));
	}

	private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		var command = dispatcher.register(literal("sphinx-kit")
				.requires(Permissions.ADMIN.require())
				.executes(context -> reply(context.getSource(), overview()))
				.then(literal("modules").executes(context -> reply(context.getSource(), modules())))
				.then(literal("status").executes(context -> status(context.getSource())))
				.then(literal("reload").executes(context -> reload(context.getSource()))));
		dispatcher.register(literal("sk").requires(Permissions.ADMIN.require()).executes(context -> reply(context.getSource(), overview())).redirect(command));
	}

	private static List<String> overview() {
		List<String> lines = new ArrayList<>();
		lines.add("Sphinx Kit " + net.caramel.sk.SphinxKit.version());
		for (ModuleRegistry.Entry entry : ModuleRegistry.entries()) {
			lines.add("  " + entry.id() + ": " + describe(entry));
		}
		lines.add("Commands: /sphinx-kit modules, /sphinx-kit status, /sphinx-kit reload");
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
		return store.describe(entry);
	}

	/** Reads the file off the server thread, then reports on it, so a slow disk never stalls the game. */
	private static int status(CommandSourceStack source) {
		MinecraftServer server = source.getServer();
		CompletableFuture.supplyAsync(store::inspect, SETTINGS)
				.whenComplete((inspection, error) -> server.execute(() -> {
					if (error != null) {
						LOGGER.error("Checking {} failed", SkConfig.SHOWN, error);
						source.sendFailure(Component.literal("Checking the settings failed, see the server log."));
						return;
					}
					reply(source, ConfigDiagnostics.status(store, inspection, entry -> entry.module().status()));
				}));
		return 1;
	}

	private static int reload(CommandSourceStack source) {
		source.sendSuccess(() -> Component.literal("Reloading Sphinx Kit..."), true);
		MinecraftServer server = source.getServer();
		// Module reloads may wait on Discord or the disk, so keep them off the server thread.
		CompletableFuture.supplyAsync(store::reloadAll, SETTINGS)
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

	private static int reply(CommandSourceStack source, List<String> lines) {
		lines.forEach(line -> source.sendSuccess(() -> Component.literal(line), false));
		return 1;
	}
}
