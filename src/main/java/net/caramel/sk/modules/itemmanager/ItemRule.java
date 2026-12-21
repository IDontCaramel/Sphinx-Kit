package net.caramel.sk.modules.itemmanager;

import java.util.OptionalInt;

/**
 * The server-wide rule for one item ID. The rate multiplies how many drop, and the chance is how many tries
 * loot gets at yielding the item. An empty limit means unlimited.
 */
public record ItemRule(double rate, double chance, OptionalInt limit, boolean enchant) {
	public static final ItemRule DEFAULT = new ItemRule(1.0, 1.0, OptionalInt.empty(), true);

	public ItemRule withRate(double rate) {
		return new ItemRule(rate, chance, limit, enchant);
	}

	public ItemRule withChance(double chance) {
		return new ItemRule(rate, chance, limit, enchant);
	}

	public ItemRule withLimit(OptionalInt limit) {
		return new ItemRule(rate, chance, limit, enchant);
	}

	public ItemRule withEnchant(boolean enchant) {
		return new ItemRule(rate, chance, limit, enchant);
	}

	public boolean isDefault() {
		return equals(DEFAULT);
	}
}
