package net.caramel.sk.modules.itemmanager;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Drops items in protected categories on death so that only the player who died can pick them up. Vanilla's item
 * target stops other players and is saved with the item. Mixins make mobs and hoppers respect it too.
 */
public final class DeathProtection {
	/** Implemented by every item entity. */
	public interface Reservable {
		/** True while Item Manager is on and only one player may pick the item up. */
		boolean sk$isReserved();
	}

	private DeathProtection() {
	}

	/**
	 * Drops the protected items reserved for {@code player}, including those on the cursor and in crafting slots,
	 * which vanilla would drop unreserved when the menu closes. Vanilla then drops whatever is left.
	 */
	public static void dropProtected(Player player) {
		ItemManagerSettings settings = ItemManagerModule.settings();
		if (settings == null || settings.protectedCategories().isEmpty()) return;
		for (ItemLimits.Location location : ItemLimits.locations(player)) {
			ItemStack stack = location.get();
			if (stack.isEmpty() || !settings.isProtected(stack)) continue;
			location.set(ItemStack.EMPTY);
			ItemEntity drop = player.createItemStackToDrop(stack, true, false);
			if (drop == null) continue;
			drop.setTarget(player.getUUID());
			player.level().addFreshEntity(drop);
		}
	}
}
