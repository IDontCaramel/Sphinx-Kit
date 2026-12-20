package net.caramel.sk.modules.lockout;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.caramel.sk.core.Permissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

final class LockoutCommands {
	private static final Logger LOGGER = LoggerFactory.getLogger("sphinx-kit/lockout");
	private static final Map<String, ResourceKey<Level>> DIMENSIONS = Map.of(
			"overworld", Level.OVERWORLD, "nether", Level.NETHER, "end", Level.END);

	private LockoutCommands() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		var lock = literal("lock");
		var unlock = literal("unlock");
		DIMENSIONS.forEach((name, dimension) -> {
			lock.then(literal(name).executes(context -> changeLock(context.getSource(), dimension, true)));
			unlock.then(literal(name).executes(context -> changeLock(context.getSource(), dimension, false)));
		});
		dispatcher.register(literal("lockout")
				.requires(Permissions.LOCKOUT_ADMIN.require())
				.executes(context -> {
					CommandSourceStack source = context.getSource();
					source.sendSuccess(() -> Component.literal(summary(LockoutStorage.get(source.getServer()))), false);
					return 1;
				})
				.then(lock)
				.then(unlock)
				.then(literal("whitelist")
						.then(literal("add").then(argument("player", GameProfileArgument.gameProfile())
								.executes(context -> whitelist(context, true))))
						.then(literal("remove").then(argument("player", GameProfileArgument.gameProfile())
								.executes(context -> whitelist(context, false)))))
				.then(literal("logs").executes(context -> logs(context.getSource()))));
	}

	static String summary(LockoutStorage storage) {
		String locked = DIMENSIONS.keySet().stream().filter(name -> storage.isLocked(DIMENSIONS.get(name)))
				.sorted().collect(Collectors.joining(", "));
		return "Locked dimensions: " + (locked.isEmpty() ? "none" : locked) + ". Whitelisted players: " + storage.whitelistSize();
	}

	private static int changeLock(CommandSourceStack source, ResourceKey<Level> dimension, boolean lock) {
		String state = lock ? "locked" : "unlocked";
		if (!LockoutStorage.get(source.getServer()).setLocked(dimension, lock)) {
			source.sendFailure(Component.literal(dimension.identifier() + " is already " + state + "."));
			return 0;
		}
		source.sendSuccess(() -> Component.literal("Portal travel to " + dimension.identifier() + " is now " + state + "."), true);
		return 1;
	}

	private static int whitelist(CommandContext<CommandSourceStack> context, boolean add) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		Collection<NameAndId> targets = GameProfileArgument.getGameProfiles(context, "player");
		if (targets.size() != 1) {
			source.sendFailure(Component.literal("Pick exactly one player."));
			return 0;
		}
		NameAndId player = targets.iterator().next();
		if (!LockoutStorage.get(source.getServer()).setWhitelisted(player.id(), add)) {
			source.sendFailure(Component.literal(player.name() + (add ? " is already on" : " is not on") + " the Lockout whitelist."));
			return 0;
		}
		source.sendSuccess(() -> Component.literal(player.name() + (add ? " can now bypass" : " can no longer bypass") + " dimension locks."), true);
		return 1;
	}

	private static int logs(CommandSourceStack source) {
		LockoutModule.log().latest().whenComplete((lines, error) -> source.getServer().execute(() -> {
			if (error != null) {
				LOGGER.error("Cannot read lockout_logs", error);
				source.sendFailure(Component.literal("Cannot read lockout_logs. See the server log."));
			} else if (lines.isEmpty()) {
				source.sendSuccess(() -> Component.literal("No blocked portal attempts."), false);
			} else {
				lines.forEach(line -> source.sendSuccess(() -> Component.literal(line), false));
			}
		}));
		return 1;
	}
}
