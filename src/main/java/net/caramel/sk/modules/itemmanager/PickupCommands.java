package net.caramel.sk.modules.itemmanager;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** {@code /pickup allow} toggles whether another player may collect the protected drops from one of your deaths. */
final class PickupCommands {
	private PickupCommands() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("pickup")
				.then(literal("allow").then(argument("player", EntityArgument.player()).executes(PickupCommands::toggle))));
	}

	private static int toggle(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		ServerPlayer owner = source.getPlayerOrException();
		ServerPlayer friend = EntityArgument.getPlayer(context, "player");
		if (friend.getUUID().equals(owner.getUUID())) {
			source.sendFailure(Component.literal("You can always pick up your own items."));
			return 0;
		}
		if (!PickupGrants.toggle(owner.getUUID(), friend.getUUID(), source.getServer().getTickCount())) {
			source.sendSuccess(() -> Component.literal(friend.getPlainTextName() + " can no longer pick up your protected items."), false);
			friend.sendSystemMessage(Component.literal(owner.getPlainTextName() + " no longer lets you pick up their protected items."));
			return 1;
		}
		source.sendSuccess(() -> Component.literal(friend.getPlainTextName() + " can pick up your protected items from one death."), false);
		friend.sendSystemMessage(Component.literal(owner.getPlainTextName() + " lets you pick up their protected items from one death."));
		return 1;
	}
}
