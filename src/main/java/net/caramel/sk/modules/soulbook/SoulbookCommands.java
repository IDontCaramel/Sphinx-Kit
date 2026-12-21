package net.caramel.sk.modules.soulbook;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.caramel.sk.core.Permissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.players.NameAndId;

import java.util.Collection;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

final class SoulbookCommands {
	private SoulbookCommands() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("soulbook")
				.requires(Permissions.SOULBOOK_ADMIN.require())
				.then(literal("reset").then(argument("player", GameProfileArgument.gameProfile()).executes(SoulbookCommands::reset))));
	}

	private static int reset(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		Collection<NameAndId> targets = GameProfileArgument.getGameProfiles(context, "player");
		if (targets.size() != 1) {
			source.sendFailure(Component.literal("Pick exactly one player."));
			return 0;
		}
		NameAndId player = targets.iterator().next();
		if (!SoulbookClaims.get(source.getServer()).release(player.id())) {
			source.sendFailure(Component.literal(player.name() + " has no soulbook."));
			return 0;
		}
		source.sendSuccess(() -> Component.literal(player.name() + "'s soulbook no longer works. They can make a new one."), true);
		return 1;
	}
}
