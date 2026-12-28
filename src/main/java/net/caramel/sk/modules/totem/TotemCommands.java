package net.caramel.sk.modules.totem;

import com.mojang.brigadier.CommandDispatcher;
import net.caramel.sk.core.Permissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.network.chat.Component;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** {@code /totem cooldown [seconds]} shows or sets the wait between totem uses. */
final class TotemCommands {
	private TotemCommands() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("totem")
				.requires(Permissions.TOTEM_EDIT.require())
				.then(literal("cooldown")
						.executes(context -> {
							context.getSource().sendSuccess(() -> Component.literal(TotemModule.describe(TotemModule.cooldown())), false);
							return 1;
						})
						.then(argument("seconds", IntegerArgument.integer(0))
								.executes(context -> setCooldown(context.getSource(), IntegerArgument.getInteger(context, "seconds"))))));
	}

	private static int setCooldown(CommandSourceStack source, int seconds) {
		String error = TotemModule.setCooldown(seconds);
		if (error != null) {
			source.sendFailure(Component.literal(error + ", kept the previous settings"));
			return 0;
		}
		source.sendSuccess(() -> Component.literal(TotemModule.describe(seconds)), true);
		return 1;
	}
}
