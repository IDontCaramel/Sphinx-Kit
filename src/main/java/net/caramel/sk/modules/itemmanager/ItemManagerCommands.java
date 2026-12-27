package net.caramel.sk.modules.itemmanager;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.caramel.sk.core.Permissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.OptionalInt;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** {@code /im rates|chance|limit|enchant} edits the server-wide rule for one item, {@code /im protect} the categories reserved for their owner on death. */
final class ItemManagerCommands {
	private static final SuggestionProvider<CommandSourceStack> ITEMS = SuggestionProviders.serverOnly(
			(server, context, builder) -> SuggestionContext.suggestResource(BuiltInRegistries.ITEM.keySet(), builder));

	private ItemManagerCommands() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(literal("im")
				.requires(Permissions.ITEMMANAGER_EDIT.require())
				.then(literal("rates").then(item().then(argument("rate", StringArgument.word())
						.executes(context -> edit(context, "rate", RuleValues::rate,
								rate -> rule -> rule.withRate(rate), rule -> "rate " + rule.rate())))))
				.then(literal("chance").then(item()
						.executes(ItemManagerCommands::showChance)
						.then(literal("reset").executes(context -> change(context, ItemRule::resetChance, rule -> "chance reset to original")))
						.then(argument("chance", StringArgument.word())
								.executes(context -> edit(context, "chance", RuleValues::chance,
										chance -> rule -> rule.withChance(chance), ItemManagerCommands::describeChance)))))
				.then(literal("limit").then(item()
						.then(literal("reset").executes(context -> change(context,
								rule -> rule.withLimit(OptionalInt.empty()), rule -> "no limit")))
						.then(argument("limit", StringArgument.word())
								.executes(context -> edit(context, "limit", RuleValues::limit,
										limit -> rule -> rule.withLimit(OptionalInt.of(limit)), rule -> "limit " + rule.limit().getAsInt())))))
				.then(literal("enchant").then(item().then(argument("enchant", StringArgument.word())
						.executes(context -> edit(context, "enchant", RuleValues::enchant,
								allowed -> rule -> rule.withEnchant(allowed),
								rule -> rule.enchant() ? "enchanting allowed" : "enchanting blocked")))))
				.then(protect()));
	}

	private static String describeChance(ItemRule rule) {
		if (rule.chancePercent().isPresent()) return "chance " + rule.chancePercent().getAsDouble() + "%";
		if (rule.hasChance()) return "legacy chance multiplier " + rule.legacyChance();
		return "original chance";
	}

	private static int showChance(CommandContext<CommandSourceStack> context) {
		CommandSourceStack source = context.getSource();
		Identifier id = IdentifierArgument.getId(context, "item");
		if (!BuiltInRegistries.ITEM.containsKey(id)) {
			source.sendFailure(Component.literal("unknown item: " + id));
			return 0;
		}
		String original = LootOdds.describe(source.getServer().reloadableRegistries().lookup(), id);
		String current = describeChance(ItemManagerModule.settings().rule(id));
		source.sendSuccess(() -> Component.literal(id + ": " + current + "\n" + original), false);
		return 1;
	}

	private static LiteralArgumentBuilder<CommandSourceStack> protect() {
		LiteralArgumentBuilder<CommandSourceStack> protect = literal("protect");
		for (ItemCategory category : ItemCategory.values()) {
			protect.then(literal(category.id())
					.executes(context -> protect(context.getSource(), category, true))
					.then(literal("true").executes(context -> protect(context.getSource(), category, true)))
					.then(literal("false").executes(context -> protect(context.getSource(), category, false))));
		}
		return protect;
	}

	private static int protect(CommandSourceStack source, ItemCategory category, boolean enabled) {
		String error = ItemManagerModule.protect(category, enabled);
		if (error != null) {
			source.sendFailure(Component.literal(error + ", kept the previous settings"));
			return 0;
		}
		source.sendSuccess(() -> Component.literal(category.id() + ": " + (enabled ? "death drops reserved for their owner" : "death drops free for anyone")), true);
		return 1;
	}

	private static RequiredArgumentBuilder<CommandSourceStack, Identifier> item() {
		return argument("item", IdentifierArgument.id()).suggests(ITEMS);
	}

	private static <T> int edit(CommandContext<CommandSourceStack> context, String argument, Function<String, T> parse,
			Function<T, UnaryOperator<ItemRule>> change, Function<ItemRule, String> describe) {
		T value;
		try {
			value = parse.apply(StringArgument.getString(context, argument));
		} catch (IllegalArgumentException e) {
			context.getSource().sendFailure(Component.literal(e.getMessage()));
			return 0;
		}
		return change(context, change.apply(value), describe);
	}

	private static int change(CommandContext<CommandSourceStack> context, UnaryOperator<ItemRule> change, Function<ItemRule, String> describe) {
		CommandSourceStack source = context.getSource();
		Identifier id = IdentifierArgument.getId(context, "item");
		if (!BuiltInRegistries.ITEM.containsKey(id)) {
			source.sendFailure(Component.literal("unknown item: " + id));
			return 0;
		}
		String error = ItemManagerModule.edit(id, change);
		if (error != null) {
			source.sendFailure(Component.literal(error + ", kept the previous settings"));
			return 0;
		}
		ItemRule rule = ItemManagerModule.settings().rule(id);
		source.sendSuccess(() -> Component.literal(id + ": " + describe.apply(rule)), true);
		return 1;
	}
}
