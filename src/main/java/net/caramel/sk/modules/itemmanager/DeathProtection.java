package net.caramel.sk.modules.itemmanager;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.Map;

/**
 * Keeps items in protected categories through death. They stay in the dead player's inventory, which is saved if
 * the player logs out before respawning, and move to the new player on respawn.
 */
public final class DeathProtection {
	private DeathProtection() {
	}

	/** Runs {@code dropAll} with the protected items set aside, then returns them to their slots. */
	public static void dropUnprotected(Inventory inventory, Runnable dropAll) {
		ItemManagerSettings settings = ItemManagerModule.settings();
		if (settings == null || settings.protectedCategories().isEmpty()) {
			dropAll.run();
			return;
		}
		Map<Integer, ItemStack> kept = new HashMap<>();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (!stack.isEmpty() && settings.isProtected(stack)) kept.put(slot, inventory.removeItemNoUpdate(slot));
		}
		dropAll.run();
		kept.forEach(inventory::setItem);
	}

	/**
	 * Vanilla has already dropped everything unprotected, so whatever is left moves over. Checking the categories
	 * again would delete items if protection was switched off while the player was dead.
	 */
	static void restore(ServerPlayer dead, ServerPlayer respawned, boolean alive) {
		if (!alive) respawned.getInventory().replaceWith(dead.getInventory());
	}
}
