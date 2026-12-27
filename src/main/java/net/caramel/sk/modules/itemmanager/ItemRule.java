package net.caramel.sk.modules.itemmanager;

import net.minecraft.resources.Identifier;

import java.util.Collections;
import java.util.Map;
import java.util.OptionalInt;
import java.util.TreeMap;

/**
 * The server-wide rule for one item ID. The rate multiplies how many drop, and the chance is how many tries
 * loot gets at yielding the item. An empty limit means unlimited. {@code maxLevels} holds the highest level
 * players may add of an enchantment, where 0 blocks it; an absent enchantment is not capped.
 */
public record ItemRule(double rate, double chance, OptionalInt limit, boolean enchant, Map<Identifier, Integer> maxLevels) {
	public static final ItemRule DEFAULT = new ItemRule(1.0, 1.0, OptionalInt.empty(), true, Map.of());

	public ItemRule {
		maxLevels = Collections.unmodifiableSortedMap(new TreeMap<>(maxLevels));
	}

	public ItemRule withRate(double rate) {
		return new ItemRule(rate, chance, limit, enchant, maxLevels);
	}

	public ItemRule withChance(double chance) {
		return new ItemRule(rate, chance, limit, enchant, maxLevels);
	}

	public ItemRule withLimit(OptionalInt limit) {
		return new ItemRule(rate, chance, limit, enchant, maxLevels);
	}

	public ItemRule withEnchant(boolean enchant) {
		return new ItemRule(rate, chance, limit, enchant, maxLevels);
	}

	/** Caps {@code enchantment} at {@code max}, or removes its cap when empty. */
	public ItemRule withMaxLevel(Identifier enchantment, OptionalInt max) {
		Map<Identifier, Integer> next = new TreeMap<>(maxLevels);
		if (max.isPresent()) next.put(enchantment, max.getAsInt());
		else next.remove(enchantment);
		return new ItemRule(rate, chance, limit, enchant, next);
	}

	public ItemRule withoutEnchantRules() {
		return new ItemRule(rate, chance, limit, true, Map.of());
	}

	/** The highest level of {@code enchantment} players may add. */
	public int maxLevel(Identifier enchantment) {
		return enchant ? maxLevels.getOrDefault(enchantment, Integer.MAX_VALUE) : 0;
	}

	public boolean restrictsEnchanting() {
		return !enchant || !maxLevels.isEmpty();
	}

	public boolean isDefault() {
		return equals(DEFAULT);
	}
}
