package net.caramel.sk.modules.itemmanager;

import com.fasterxml.jackson.databind.JsonNode;
import net.caramel.sk.core.SettingsException;
import net.caramel.sk.core.SettingsFormat;
import net.caramel.sk.core.SettingsTable;
import net.caramel.sk.core.TomlEdit;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * Item Manager's settings: storage counting switches, the categories reserved for their owner on death, and the rules that
 * differ from the default, keyed by item ID in sorted order. Immutable, so one snapshot can be shared by every thread.
 */
public record ItemManagerSettings(boolean countBundles, boolean countShulkers, Set<ItemCategory> protectedCategories,
		Map<Identifier, ItemRule> rules) {
	public static final ItemManagerSettings DEFAULT = new ItemManagerSettings(true, true, Set.of(), Map.of());

	private static final Set<String> SWITCHES = Set.of("count_bundle_contents", "count_shulker_contents");

	/** {@code [item-manager]} with the counting switches, {@code [item-manager.protect]} with a switch per category, and one {@code [item-manager.items."<id>"]} table per rule, with enchantment caps in its {@code enchantments} table. */
	public static final SettingsFormat<ItemManagerSettings> FORMAT = new SettingsFormat<>(
			table -> {
				table.allowOnly(Set.of("count_bundle_contents", "count_shulker_contents", "protect", "items"));
				return read(table, table.table("protect"), table.table("items"));
			},
			(settings, table) -> {
				table.put("count_bundle_contents", settings.countBundles()).put("count_shulker_contents", settings.countShulkers());
				for (ItemCategory category : ItemCategory.values()) {
					table.table("protect").put(category.id(), settings.protectedCategories().contains(category));
				}
				settings.rules().forEach((id, rule) -> {
					var written = table.table("items").table(id.toString());
					if (rule.rate() != 1.0) written.put("rate", rule.rate());
					if (rule.legacyChance() != 1.0) written.put("chance", rule.legacyChance());
					rule.chancePercent().ifPresent(percent -> written.put("chance_percent", percent));
					rule.limit().ifPresent(limit -> written.put("limit", limit));
					if (!rule.enchant()) written.put("enchant", false);
					rule.maxLevels().forEach((enchantment, max) -> written.table("enchantments").put(enchantment.toString(), max));
				});
			},
			List.of(new SettingsFormat.LegacySource<>("sphinx-kit/item-manager.toml", root -> {
				root.allowOnly(Set.of("limits", "items"));
				SettingsTable limits = root.table("limits");
				limits.allowOnly(SWITCHES);
				return read(limits, SettingsTable.of(List.of(), null), root.table("items"));
			})));

	private static ItemManagerSettings read(SettingsTable switches, SettingsTable protect, SettingsTable items) throws SettingsException {
		List<SettingsException.Issue> issues = new ArrayList<>();
		boolean bundles = true;
		boolean shulkers = true;
		try {
			bundles = switches.bool("count_bundle_contents", true);
		} catch (SettingsException e) {
			issues.addAll(e.issues());
		}
		try {
			shulkers = switches.bool("count_shulker_contents", true);
		} catch (SettingsException e) {
			issues.addAll(e.issues());
		}
		try {
			protect.allowOnly(ItemCategory.IDS);
		} catch (SettingsException e) {
			issues.addAll(e.issues());
		}
		Set<ItemCategory> protectedCategories = EnumSet.noneOf(ItemCategory.class);
		for (ItemCategory category : ItemCategory.values()) {
			try {
				if (protect.bool(category.id(), false)) protectedCategories.add(category);
			} catch (SettingsException e) {
				issues.addAll(e.issues());
			}
		}
		Map<Identifier, ItemRule> rules = new LinkedHashMap<>();
		for (Map.Entry<String, JsonNode> entry : items.entries()) {
			try {
				Identifier id = Identifier.tryParse(entry.getKey());
				if (id == null) throw items.problem(entry.getKey(), "is not a valid item ID");
				if (rules.containsKey(id)) throw items.problem(entry.getKey(), "names the same item as another rule");
				rules.put(id, rule(items.table(entry.getKey())));
			} catch (SettingsException e) {
				issues.addAll(e.issues());
			}
		}
		if (!issues.isEmpty()) throw new SettingsException(issues);
		return new ItemManagerSettings(bundles, shulkers, protectedCategories, rules);
	}

	private static ItemRule rule(SettingsTable table) throws SettingsException {
		table.allowOnly(Set.of("rate", "chance", "chance_percent", "limit", "enchant", "enchantments"));
		double rate = number(table, "rate", RuleValues.MAX_RATE);
		double chance = number(table, "chance", RuleValues.MAX_CHANCE);
		OptionalInt limit = table.has("limit")
				? OptionalInt.of(table.integer("limit", 0, 0, Integer.MAX_VALUE, "must be a whole number of at least 0"))
				: OptionalInt.empty();
		ItemRule rule = new ItemRule(rate, chance, limit, table.bool("enchant", true), maxLevels(table.table("enchantments")), OptionalDouble.empty());
		if (!table.has("chance_percent")) return rule;
		if (table.has("chance")) throw table.problem("chance_percent", "cannot be combined with legacy chance");
		return rule.withChance(number(table, "chance_percent", RuleValues.MAX_CHANCE));
	}

	private static Map<Identifier, Integer> maxLevels(SettingsTable table) throws SettingsException {
		Map<Identifier, Integer> levels = new LinkedHashMap<>();
		for (Map.Entry<String, JsonNode> entry : table.entries()) {
			Identifier id = Identifier.tryParse(entry.getKey());
			if (id == null) throw table.problem(entry.getKey(), "is not a valid enchantment ID");
			int max = table.integer(entry.getKey(), 0, 0, RuleValues.MAX_ENCHANT_LEVEL,
					"must be a whole number from 0 to " + RuleValues.MAX_ENCHANT_LEVEL);
			if (levels.put(id, max) != null) throw table.problem(entry.getKey(), "names the same enchantment as another entry");
		}
		return levels;
	}

	private static double number(SettingsTable table, String key, double max) throws SettingsException {
		JsonNode raw = table.raw().path(key);
		if (raw.isMissingNode()) return 1.0;
		if (!raw.isNumber() || !Double.isFinite(raw.doubleValue()) || raw.doubleValue() < 0 || raw.doubleValue() > max) {
			throw table.problem(key, "must be a number from 0 to " + (int) max);
		}
		return raw.doubleValue() == 0 ? 0.0 : raw.doubleValue();
	}

	/**
	 * The edits that save {@code next} as the rule for {@code id}. An existing rule keeps the key it is written
	 * under, such as {@code diamond} for {@code minecraft:diamond}.
	 */
	public static List<TomlEdit> edits(JsonNode section, Identifier id, ItemRule next) {
		String key = id.toString();
		for (Iterator<String> keys = section.path("items").fieldNames(); keys.hasNext(); ) {
			String written = keys.next();
			if (id.equals(Identifier.tryParse(written))) key = written;
		}
		List<String> table = List.of("item-manager", "items", key);
		List<TomlEdit> edits = new ArrayList<>();
		edits.add(next.rate() == 1.0 ? new TomlEdit.Remove(table, "rate") : new TomlEdit.Put(table, "rate", next.rate()));
		edits.add(next.legacyChance() == 1.0 ? new TomlEdit.Remove(table, "chance") : new TomlEdit.Put(table, "chance", next.legacyChance()));
		edits.add(next.chancePercent().isPresent() ? new TomlEdit.Put(table, "chance_percent", next.chancePercent().getAsDouble())
				: new TomlEdit.Remove(table, "chance_percent"));
		edits.add(next.limit().isPresent() ? new TomlEdit.Put(table, "limit", next.limit().getAsInt()) : new TomlEdit.Remove(table, "limit"));
		edits.add(next.enchant() ? new TomlEdit.Remove(table, "enchant") : new TomlEdit.Put(table, "enchant", false));
		edits.addAll(maxLevelEdits(section.path("items").path(key).path("enchantments"), table, next.maxLevels()));
		if (next.isDefault()) edits.add(new TomlEdit.DropEmptyTable(table));
		return edits;
	}

	/** Touches only the caps that change, so a hand-written inline table does not get in the way of other edits. */
	private static List<TomlEdit> maxLevelEdits(JsonNode written, List<String> rule, Map<Identifier, Integer> next) {
		List<String> table = Stream.concat(rule.stream(), Stream.of("enchantments")).toList();
		List<TomlEdit> edits = new ArrayList<>();
		Map<Identifier, Integer> added = new TreeMap<>(next);
		for (Iterator<String> keys = written.fieldNames(); keys.hasNext(); ) {
			String key = keys.next();
			Integer max = added.remove(Identifier.tryParse(key));
			if (max == null) edits.add(new TomlEdit.Remove(table, key));
			else if (written.path(key).intValue() != max) edits.add(new TomlEdit.Put(table, key, max));
		}
		added.forEach((id, max) -> edits.add(new TomlEdit.Put(table, id.toString(), max)));
		if (next.isEmpty()) edits.add(new TomlEdit.DropEmptyTable(table));
		return edits;
	}

	/** The edits that remove every item rule. */
	static List<TomlEdit> resetEdits(JsonNode section) {
		List<TomlEdit> edits = new ArrayList<>();
		for (Iterator<String> keys = section.path("items").fieldNames(); keys.hasNext(); ) {
			edits.addAll(edits(section, Identifier.parse(keys.next()), ItemRule.DEFAULT));
		}
		return edits;
	}

	/** The edit that switches protection of {@code category}. */
	static TomlEdit protectEdit(ItemCategory category, boolean enabled) {
		return new TomlEdit.Put(List.of("item-manager", "protect"), category.id(), enabled);
	}

	public ItemManagerSettings {
		protectedCategories = Set.copyOf(protectedCategories);
		TreeMap<Identifier, ItemRule> overrides = new TreeMap<>();
		rules.forEach((id, rule) -> {
			if (!rule.isDefault()) overrides.put(id, rule);
		});
		rules = java.util.Collections.unmodifiableSortedMap(overrides);
	}

	public ItemRule rule(Identifier id) {
		return rules.getOrDefault(id, ItemRule.DEFAULT);
	}

	public ItemManagerSettings with(Identifier id, UnaryOperator<ItemRule> change) {
		TreeMap<Identifier, ItemRule> next = new TreeMap<>(rules);
		next.put(id, change.apply(rule(id)));
		return new ItemManagerSettings(countBundles, countShulkers, protectedCategories, next);
	}

	/** True when {@code stack} is reserved for its owner on death. */
	public boolean isProtected(ItemStack stack) {
		for (ItemCategory category : protectedCategories) {
			if (category.contains(stack)) return true;
		}
		return false;
	}

	/** True when any rule caps possession, so inventory checks can be skipped entirely otherwise. */
	public boolean hasLimits() {
		for (ItemRule rule : rules.values()) {
			if (rule.limit().isPresent()) return true;
		}
		return false;
	}
}
