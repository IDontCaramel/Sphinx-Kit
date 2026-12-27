package net.caramel.sk.modules.itemmanager;

import net.minecraft.resources.Identifier;

import java.util.Collections;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.TreeMap;

/**
 * The server-wide rule for one item ID. An empty limit means unlimited. {@code maxLevels} holds the highest level
 * players may add of an enchantment, where 0 blocks it; an absent enchantment is not capped. Older files store a
 * retry multiplier in {@code legacyChance}. Setting or resetting a percentage clears that multiplier.
 */
public record ItemRule(double rate, double legacyChance, OptionalInt limit, boolean enchant, Map<Identifier, Integer> maxLevels,
		OptionalDouble chancePercent) {
	public static final ItemRule DEFAULT = new ItemRule(1.0, 1.0, OptionalInt.empty(), true);

	public ItemRule {
		if (chancePercent.isPresent() && legacyChance != 1.0) throw new IllegalArgumentException("Conflicting chance rules");
		maxLevels = Collections.unmodifiableSortedMap(new TreeMap<>(maxLevels));
	}

	public ItemRule(double rate, double legacyChance, OptionalInt limit, boolean enchant) {
		this(rate, legacyChance, limit, enchant, Map.of(), OptionalDouble.empty());
	}

	public boolean hasChance() {
		return chancePercent.isPresent() || legacyChance != 1.0;
	}

	public ItemRule withRate(double rate) {
		return new ItemRule(rate, legacyChance, limit, enchant, maxLevels, chancePercent);
	}

	public ItemRule withChance(double percent) {
		return new ItemRule(rate, 1.0, limit, enchant, maxLevels, OptionalDouble.of(percent));
	}

	public ItemRule resetChance() {
		return new ItemRule(rate, 1.0, limit, enchant, maxLevels, OptionalDouble.empty());
	}

	public ItemRule withLimit(OptionalInt limit) {
		return new ItemRule(rate, legacyChance, limit, enchant, maxLevels, chancePercent);
	}

	public ItemRule withEnchant(boolean enchant) {
		return new ItemRule(rate, legacyChance, limit, enchant, maxLevels, chancePercent);
	}

	/** Caps {@code enchantment} at {@code max}, or removes its cap when empty. */
	public ItemRule withMaxLevel(Identifier enchantment, OptionalInt max) {
		Map<Identifier, Integer> next = new TreeMap<>(maxLevels);
		if (max.isPresent()) next.put(enchantment, max.getAsInt());
		else next.remove(enchantment);
		return new ItemRule(rate, legacyChance, limit, enchant, next, chancePercent);
	}

	public ItemRule withoutEnchantRules() {
		return new ItemRule(rate, legacyChance, limit, true, Map.of(), chancePercent);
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
