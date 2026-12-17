package net.caramel.sphinx.core;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.OptionalInt;
import java.util.function.BiFunction;

/**
 * How many items a player may receive, for modules that hand out items, such as Locksmith purchases.
 * Item Manager installs the limits. Without it every offer fits.
 */
public final class ItemAllowance {
	private static volatile BiFunction<ServerPlayer, ItemStack, OptionalInt> limits = (player, offer) -> OptionalInt.empty();

	private ItemAllowance() {
	}

	public static void install(BiFunction<ServerPlayer, ItemStack, OptionalInt> policy) {
		limits = policy;
	}

	/** The number of items of {@code offer} the player may receive now, or empty when no limit governs it. */
	public static OptionalInt allowedUnits(ServerPlayer player, ItemStack offer) {
		return limits.apply(player, offer);
	}
}
