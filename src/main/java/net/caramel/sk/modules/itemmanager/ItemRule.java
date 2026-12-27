package net.caramel.sk.modules.itemmanager;

import java.util.OptionalDouble;
import java.util.OptionalInt;

/** Older files store a retry multiplier. Setting or resetting a percentage clears that multiplier. */
public record ItemRule(double rate, double legacyChance, OptionalInt limit, boolean enchant, OptionalDouble chancePercent) {
	public static final ItemRule DEFAULT = new ItemRule(1.0, 1.0, OptionalInt.empty(), true);

	public ItemRule {
		if (chancePercent.isPresent() && legacyChance != 1.0) throw new IllegalArgumentException("Conflicting chance rules");
	}

	public ItemRule(double rate, double legacyChance, OptionalInt limit, boolean enchant) {
		this(rate, legacyChance, limit, enchant, OptionalDouble.empty());
	}

	public boolean hasChance() {
		return chancePercent.isPresent() || legacyChance != 1.0;
	}

	public ItemRule withRate(double rate) {
		return new ItemRule(rate, legacyChance, limit, enchant, chancePercent);
	}

	public ItemRule withChance(double percent) {
		return new ItemRule(rate, 1.0, limit, enchant, OptionalDouble.of(percent));
	}

	public ItemRule resetChance() {
		return new ItemRule(rate, 1.0, limit, enchant);
	}

	public ItemRule withLimit(OptionalInt limit) {
		return new ItemRule(rate, legacyChance, limit, enchant, chancePercent);
	}

	public ItemRule withEnchant(boolean enchant) {
		return new ItemRule(rate, legacyChance, limit, enchant, chancePercent);
	}

	public boolean isDefault() {
		return equals(DEFAULT);
	}
}
