package net.caramel.sk.modules.towns;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.caramel.sk.core.Permissions;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;
import static net.minecraft.commands.arguments.StringArgument.getString;
import static net.minecraft.commands.arguments.StringArgument.word;

/** {@code /town create|stats|disband|confirm|invite|accept|leave|remove}. */
final class TownCommands {
	private static final int MAX_NAME_LENGTH = 32;
	private static final long CONFIRM_MILLIS = 30_000;

	private static final SuggestionProvider<CommandSourceStack> TOWNS = SuggestionProviders.serverOnly(
			(server, context, builder) -> SuggestionContext.suggest(TownStorage.find(server).stream()
					.flatMap(storage -> storage.towns().stream()).map(Town::name), builder));
	private static final SuggestionProvider<CommandSourceStack> ALL_TOWNS = SuggestionProviders.serverOnly(
			(server, context, builder) -> SuggestionContext.suggest(TownStorage.find(server).stream()
					.flatMap(storage -> Stream.concat(storage.towns().stream(), storage.disbanded().stream()))
					.map(Town::name).distinct(), builder));
	private static final SuggestionProvider<CommandSourceStack> REMOVABLE_MEMBERS = SuggestionProviders.serverOnly(
			(server, context, builder) -> SuggestionContext.suggest(removableMembers(server, context.getSource().entity()), builder));

	private record PendingDisband(Town town, long expiresAt) {
	}

	/** Disbands waiting for /town confirm, by player. The console and command blocks share {@link Util#NIL_UUID}. */
	private static final Map<UUID, PendingDisband> PENDING = new HashMap<>();
	private static final TownInvites INVITES = new TownInvites();

	private TownCommands() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("town")
				.then(literal("create")
						.requires(Permissions.TOWNS_ADMIN.require())
						.then(argument("name", word())
								.then(argument("player", GameProfileArgument.gameProfile())
										.executes(TownCommands::create))))
				.then(literal("stats")
						.executes(TownCommands::listPrevious)
						.then(argument("name", word())
								.suggests(ALL_TOWNS)
								.executes(TownCommands::stats)))
				.then(literal("disband")
						.executes(TownCommands::disbandOwn)
						.then(argument("name", word())
								.requires(Permissions.TOWNS_ADMIN.require())
								.suggests(TOWNS)
								.executes(TownCommands::disbandNamed)))
				.then(literal("confirm")
						.executes(TownCommands::confirm))
				.then(literal("invite")
						.then(argument("player", EntityArgument.player())
								.executes(TownCommands::invite)))
				.then(literal("accept")
						.then(argument("name", word())
								.executes(TownCommands::accept)))
				.then(literal("leave")
						.executes(TownCommands::leave))
				.then(literal("remove")
						.then(argument("player", word())
								.suggests(REMOVABLE_MEMBERS)
								.executes(TownCommands::remove))));
	}

	static void clearPending() {
		PENDING.clear();
		INVITES.clear();
	}

	private static int create(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		Collection<NameAndId> targets = GameProfileArgument.getGameProfiles(context, "player");
		if (targets.size() != 1) return fail(source, "Pick exactly one player.");
		NameAndId player = targets.iterator().next();
		String name = getString(context, "name");
		if (name.length() > MAX_NAME_LENGTH) return fail(source, "A town name can have at most " + MAX_NAME_LENGTH + " characters.");
		TownsSettings settings = TownsModule.settings();
		return switch (TownStorage.get(source.getServer())
				.create(name, player.id(), player.name(), System.currentTimeMillis(), settings)) {
			case NAME_TAKEN -> fail(source, "A town named " + name + " already exists.");
			case ALREADY_IN_TOWN -> fail(source, player.name() + " is already in a town.");
			case CREATED -> {
				int needed = settings.minPlayers() - 1;
				String warning = needed == 0 ? "" : " " + needed + " more " + (needed == 1 ? "player has" : "players have")
						+ " to join within 1 hour or it will be disbanded.";
				TownsModule.tell(source.getServer(), player.id(), "You now lead " + name + "." + warning + " Use /town invite.");
				yield succeed(source, "Created the town " + name + " with " + player.name() + " as leader." + warning);
			}
		};
	}

	private static int listPrevious(CommandContext<CommandSourceStack> context) {
		CommandSourceStack source = context.getSource();
		List<Town> towns = TownStorage.find(source.getServer()).map(TownStorage::disbanded).orElse(List.of());
		if (towns.isEmpty()) return succeed(source, "No towns have been disbanded.");
		for (Town town : towns.reversed()) {
			succeed(source, town.name() + " (disbanded) — Leader: " + town.members().get(town.owner()));
		}
		return 1;
	}

	private static int stats(CommandContext<CommandSourceStack> context) {
		CommandSourceStack source = context.getSource();
		String name = getString(context, "name");
		Optional<TownStorage> storage = TownStorage.find(source.getServer());
		Optional<Town> active = storage.flatMap(data -> data.byName(name));
		List<Town> past = storage.stream().flatMap(data -> data.disbanded().stream())
				.filter(town -> town.name().equalsIgnoreCase(name)).toList();
		if (active.isEmpty() && past.isEmpty()) return fail(source, "There is no town named " + name + ".");
		active.ifPresent(town -> showStats(source, town, false));
		for (Town town : past.reversed()) showStats(source, town, true);
		return 1;
	}

	private static void showStats(CommandSourceStack source, Town town, boolean disbanded) {
		succeed(source, town.name() + (disbanded ? " (disbanded)" : " (active)")
				+ "\nLeader: " + town.members().get(town.owner())
				+ (disbanded ? "\nMembers at disbandment: " : "\nCurrent members: ") + String.join(", ", town.members().values())
				+ "\nPrevious members: " + (town.previousMembers().isEmpty() ? "None" : String.join(", ", town.previousMembers().values())));
	}

	private static int disbandOwn(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		Optional<Town> town = ownTown(source);
		return town.isEmpty() ? notAnOwner(source) : askToConfirm(source, town.get());
	}

	private static int disbandNamed(CommandContext<CommandSourceStack> context) {
		CommandSourceStack source = context.getSource();
		String name = getString(context, "name");
		Optional<Town> town = TownStorage.find(source.getServer()).flatMap(storage -> storage.byName(name));
		return town.isEmpty() ? fail(source, "There is no town named " + name + ".") : askToConfirm(source, town.get());
	}

	private static int askToConfirm(CommandSourceStack source, Town town) {
		PENDING.put(callerId(source), new PendingDisband(town, System.currentTimeMillis() + CONFIRM_MILLIS));
		source.sendSuccess(() -> Component.literal("Run ")
				.append(Component.literal("/town confirm").withStyle(style -> style.withUnderlined(true)
						.withClickEvent(new ClickEvent.RunCommand("/town confirm"))))
				.append(" within 30 seconds to disband " + town.name() + "."), false);
		return 1;
	}

	private static int confirm(CommandContext<CommandSourceStack> context) {
		CommandSourceStack source = context.getSource();
		MinecraftServer server = source.getServer();
		UUID caller = callerId(source);
		PendingDisband pending = PENDING.remove(caller);
		if (pending == null || System.currentTimeMillis() >= pending.expiresAt()) return fail(source, "There is nothing to confirm.");
		Town town = pending.town();
		if (!town.owner().equals(caller) && !Permissions.TOWNS_ADMIN.check(source)) {
			return fail(source, "You may no longer disband " + town.name() + ".");
		}
		if (!TownStorage.get(server).disband(town)) return fail(source, "The town " + town.name() + " no longer exists.");
		for (UUID member : town.members().keySet()) {
			if (!member.equals(caller)) TownsModule.tell(server, member, "The town " + town.name() + " was disbanded.");
		}
		return succeed(source, "Disbanded " + town.name() + ".");
	}

	private static int invite(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		Optional<Town> own = ownTown(source);
		if (own.isEmpty()) return notAnOwner(source);
		Town town = own.get();
		ServerPlayer player = EntityArgument.getPlayer(context, "player");
		String name = player.getGameProfile().name();
		if (TownStorage.get(source.getServer()).byMember(player.getUUID()).isPresent()) return fail(source, name + " is already in a town.");
		int maxPlayers = TownsModule.settings().maxPlayers();
		if (town.members().size() >= maxPlayers) return full(source, town, maxPlayers);
		if (!INVITES.invite(player.getUUID(), town, System.currentTimeMillis())) {
			return fail(source, name + " already has an open invitation to " + town.name() + ".");
		}
		String command = "/town accept " + town.name();
		player.sendSystemMessage(Component.literal(source.getTextName() + " invited you to the town " + town.name() + ". ")
				.append(Component.literal("[Accept]").withStyle(style -> style.withColor(ChatFormatting.GREEN)
						.withClickEvent(new ClickEvent.RunCommand(command))))
				.append(" The invitation is valid for " + TownInvites.VALID_MINUTES + " minutes."));
		return succeed(source, "Invited " + name + " to " + town.name() + ".");
	}

	private static int accept(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		ServerPlayer player = source.getPlayerOrException();
		String townName = getString(context, "name");
		TownStorage storage = TownStorage.get(source.getServer());
		Optional<Town> invited = storage.byName(townName)
				.filter(town -> INVITES.take(player.getUUID(), town, System.currentTimeMillis()));
		if (invited.isEmpty()) return fail(source, "You have no open invitation to " + townName + ".");
		Town town = invited.get();
		String name = player.getGameProfile().name();
		TownsSettings settings = TownsModule.settings();
		return switch (storage.add(town, player.getUUID(), name, settings)) {
			case ALREADY_IN_TOWN -> fail(source, "You are already in a town.");
			case FULL -> full(source, town, settings.maxPlayers());
			case ADDED -> {
				TownsModule.tell(source.getServer(), town.owner(), name + " joined " + town.name() + ".");
				yield succeed(source, "You joined the town " + town.name() + ".");
			}
		};
	}

	private static int leave(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		ServerPlayer player = source.getPlayerOrException();
		TownStorage storage = TownStorage.get(source.getServer());
		Optional<Town> current = storage.byMember(player.getUUID());
		if (current.isEmpty()) return fail(source, "You are not in a town.");
		Town town = current.get();
		if (storage.remove(town, player.getUUID()) == TownStorage.RemoveResult.IS_OWNER) {
			return fail(source, "You own " + town.name() + ". Use /town disband to disband it.");
		}
		TownsModule.tell(source.getServer(), town.owner(), player.getGameProfile().name() + " left " + town.name() + ".");
		return succeed(source, "You left the town " + town.name() + ".");
	}

	private static int remove(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		Optional<Town> own = ownTown(source);
		if (own.isEmpty()) return notAnOwner(source);
		Town town = own.get();
		String name = getString(context, "player");
		Optional<UUID> member = town.findMember(name);
		return switch (TownStorage.get(source.getServer()).remove(town, name)) {
			case NOT_A_MEMBER -> fail(source, name + " is not in " + town.name() + ".");
			case IS_OWNER -> fail(source, "You cannot remove yourself. Use /town disband to disband the town.");
			case REMOVED -> {
				TownsModule.tell(source.getServer(), member.orElseThrow(), "You were removed from the town " + town.name() + ".");
				yield succeed(source, "Removed " + name + " from " + town.name() + ".");
			}
		};
	}

	private static Optional<Town> ownTown(CommandSourceStack source) throws CommandSyntaxException {
		UUID id = source.getPlayerOrException().getUUID();
		return TownStorage.find(source.getServer()).flatMap(storage -> storage.byOwner(id));
	}

	private static Stream<String> removableMembers(MinecraftServer server, Entity caller) {
		if (caller == null) return Stream.empty();
		return TownStorage.find(server).flatMap(storage -> storage.byOwner(caller.getUUID())).stream()
				.flatMap(town -> town.members().entrySet().stream().filter(member -> !member.getKey().equals(town.owner())))
				.map(Map.Entry::getValue);
	}

	private static UUID callerId(CommandSourceStack source) {
		ServerPlayer player = source.getPlayer();
		return player == null ? Util.NIL_UUID : player.getUUID();
	}

	private static int full(CommandSourceStack source, Town town, int maxPlayers) {
		return fail(source, town.name() + " is full. A town can have at most " + maxPlayers + " players.");
	}

	private static int notAnOwner(CommandSourceStack source) {
		return fail(source, "You do not own a town.");
	}

	private static int succeed(CommandSourceStack source, String message) {
		source.sendSuccess(() -> Component.literal(message), false);
		return 1;
	}

	private static int fail(CommandSourceStack source, String message) {
		source.sendFailure(Component.literal(message));
		return 0;
	}
}
