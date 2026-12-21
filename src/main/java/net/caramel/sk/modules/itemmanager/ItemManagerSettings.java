package net.caramel.sk.modules.itemmanager;

import com.fasterxml.jackson.databind.JsonNode;
import net.caramel.sk.core.SettingsException;
import net.caramel.sk.core.SettingsFormat;
import net.caramel.sk.core.SettingsTable;
import net.caramel.sk.core.TomlEdit;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/**
 * Item Manager's settings: storage counting switches and the rules that differ from the default,
 * keyed by item ID in sorted order. Immutable, so one snapshot can be shared by every thread.
 */
public record ItemManagerSettings(boolean countBundles, boolean countShulkers, Map<Identifier, ItemRule> rules) {
	public static final ItemManagerSettings DEFAULT = new ItemManagerSettings(true, true, Map.of());

	private static final Set<String> SWITCHES = Set.of("count_bundle_contents", "count_shulker_contents");

	/** {@code [item-manager]} with the counting switches, and one {@code [item-manager.items."<id>"]} table per rule. */
	public static final SettingsFormat<ItemManagerSettings> FORMAT = new SettingsFormat<>(
			table -> {
				table.allowOnly(Set.of("count_bundle_contents", "count_shulker_contents", "items"));
				return read(table, table.table("items"));
			},
			(settings, table) -> {
				table.put("count_bundle_contents", settings.countBundles()).put("count_shulker_contents", settings.countShulkers());
				settings.rules().forEach((id, rule) -> {
					var written = table.table("items").table(id.toString());
					if (rule.rate() != 1.0) written.put("rate", rule.rate());
					if (rule.chance() != 1.0) written.put("chance", rule.chance());
					rule.limit().ifPresent(limit -> written.put("limit", limit));
					if (!rule.enchant()) written.put("enchant", false);
				});
			},
			List.of(new SettingsFormat.LegacySource<>("sphinx-kit/item-manager.toml", root -> {
				root.allowOnly(Set.of("limits", "items"));
				SettingsTable limits = root.table("limits");
				limits.allowOnly(SWITCHES);
				return read(limits, root.table("items"));
			})));

	private static ItemManagerSettings read(SettingsTable switches, SettingsTable items) throws SettingsException {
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
		return new ItemManagerSettings(bundles, shulkers, rules);
	}

	private static ItemRule rule(SettingsTable table) throws SettingsException {
		table.allowOnly(Set.of("rate", "chance", "limit", "enchant"));
		double rate = multiplier(table, "rate", RuleValues.MAX_RATE);
		double chance = multiplier(table, "chance", RuleValues.MAX_CHANCE);
		OptionalInt limit = table.has("limit")
				? OptionalInt.of(table.integer("limit", 0, 0, Integer.MAX_VALUE, "must be a whole number of at least 0"))
				: OptionalInt.empty();
		return new ItemRule(rate, chance, limit, table.bool("enchant", true));
	}

	private static double multiplier(SettingsTable table, String key, double max) throws SettingsException {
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
		edits.add(next.chance() == 1.0 ? new TomlEdit.Remove(table, "chance") : new TomlEdit.Put(table, "chance", next.chance()));
		edits.add(next.limit().isPresent() ? new TomlEdit.Put(table, "limit", next.limit().getAsInt()) : new TomlEdit.Remove(table, "limit"));
		edits.add(next.enchant() ? new TomlEdit.Remove(table, "enchant") : new TomlEdit.Put(table, "enchant", false));
		if (next.isDefault()) edits.add(new TomlEdit.DropEmptyTable(table));
		return edits;
	}

	public ItemManagerSettings {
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
		return new ItemManagerSettings(countBundles, countShulkers, next);
	}

	/** True when any rule caps possession, so inventory checks can be skipped entirely otherwise. */
	public boolean hasLimits() {
		return rules.values().stream().anyMatch(rule -> rule.limit().isPresent());
	}
}
