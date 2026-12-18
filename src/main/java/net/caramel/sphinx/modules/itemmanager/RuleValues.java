package net.caramel.sphinx.modules.itemmanager;

/** Parses rule values from commands and from item-manager.toml with the same checks and messages. */
public final class RuleValues {
	/** The largest accepted rate. It bounds one generated stack of 64 at 6,400 items. */
	public static final double MAX_RATE = 100.0;

	private RuleValues() {
	}

	public static double rate(String raw) {
		double value;
		try {
			value = Double.parseDouble(raw);
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException("rate \"" + raw + "\" is not a number");
		}
		return rate(value, raw);
	}

	public static double rate(double value, String shown) {
		if (!Double.isFinite(value)) throw new IllegalArgumentException("rate " + shown + " must be a finite number");
		if (value < 0) throw new IllegalArgumentException("rate " + shown + " cannot be negative");
		if (value > MAX_RATE) throw new IllegalArgumentException("rate " + shown + " exceeds the maximum of " + (int) MAX_RATE);
		return value == 0 ? 0.0 : value;
	}

	public static int limit(String raw) {
		if (!raw.matches("-?\\d+")) throw new IllegalArgumentException("limit \"" + raw + "\" must be a whole number");
		if (raw.startsWith("-")) throw new IllegalArgumentException("limit " + raw + " cannot be negative");
		try {
			return Integer.parseInt(raw);
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException("limit " + raw + " exceeds the maximum of " + Integer.MAX_VALUE);
		}
	}

	public static boolean enchant(String raw) {
		return switch (raw) {
			case "true" -> true;
			case "false" -> false;
			default -> throw new IllegalArgumentException("\"" + raw + "\" must be true or false");
		};
	}
}
