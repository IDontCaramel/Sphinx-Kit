package net.caramel.sphinx.modules.itemmanager;

import java.util.OptionalInt;

/** The server-wide rule for one item ID. An empty limit means unlimited. */
public record ItemRule(double rate, OptionalInt limit, boolean enchant) {
	public static final ItemRule DEFAULT = new ItemRule(1.0, OptionalInt.empty(), true);

	public ItemRule withRate(double rate) {
		return new ItemRule(rate, limit, enchant);
	}

	public ItemRule withLimit(OptionalInt limit) {
		return new ItemRule(rate, limit, enchant);
	}

	public ItemRule withEnchant(boolean enchant) {
		return new ItemRule(rate, limit, enchant);
	}

	public boolean isDefault() {
		return equals(DEFAULT);
	}
}
