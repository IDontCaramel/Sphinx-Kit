package net.caramel.sphinx.modules.sentinel;

import com.mojang.brigadier.CommandDispatcher;
import net.caramel.sphinx.core.Permissions;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.players.NameAndId;

import java.util.Collection;
import java.util.concurrent.CompletableFuture;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

final class SentinelCommands {
	private SentinelCommands() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("sban")
				.requires(Permissions.SENTINEL_BAN.require(() -> SentinelModule.config().features.bans,
						() -> SentinelModule.config().permissions.sbanLevel))
				.then(argument("player", GameProfileArgument.gameProfile())
						.then(argument("days", IntegerArgument.integer(1))
								.then(argument("reason", StringArgument.greedyString())
										.executes(SentinelCommands::sban)))));

		dispatcher.register(literal("sentinel")
				.requires(Permissions.ADMIN.require(Permissions.LEGACY_SENTINEL_RELOAD,
						() -> SentinelModule.config().permissions.reloadLevel))
				.then(literal("reload").executes(SentinelCommands::reload)));
	}

	private static int reload(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		source.sendSuccess(() -> Component.literal("Reloading Sentinel..."), true);
		// Reconnecting to Discord can take seconds, so keep it off the server thread.
		CompletableFuture.supplyAsync(SentinelModule::reloadFromCommand, SentinelModule.EXECUTOR).whenComplete((result, error) -> {
			if (error != null) SentinelModule.LOGGER.error("Reloading Sentinel failed", error);
			SentinelModule.onServerThread(() -> {
				if (error == null) {
					source.sendSuccess(() -> Component.literal(result), true);
				} else {
					source.sendFailure(Component.literal("Reloading Sentinel failed, see the server log."));
				}
			});
		});
		return 1;
	}

	private static int sban(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		CommandSourceStack source = ctx.getSource();
		Collection<NameAndId> targets = GameProfileArgument.getGameProfiles(ctx, "player");
		if (targets.size() != 1) {
			source.sendFailure(Component.literal("Pick exactly one player."));
			return 0;
		}
		NameAndId target = targets.iterator().next();
		int days = IntegerArgument.getInteger(ctx, "days");
		int maxDays = SentinelModule.config().bans.maxDays;
		if (days > maxDays) {
			source.sendFailure(Component.literal("A ban can last at most " + maxDays + " days."));
			return 0;
		}
		String reason = StringArgument.getString(ctx, "reason");

		SentinelModule.bans().ban(source.getServer(), target, days, reason, source.getTextName(),
				warning -> source.sendFailure(Component.literal(warning)));
		source.sendSuccess(() -> Component.literal("Banned " + target.name() + " for " + days + " days: " + reason), true);
		return 1;
	}
}
