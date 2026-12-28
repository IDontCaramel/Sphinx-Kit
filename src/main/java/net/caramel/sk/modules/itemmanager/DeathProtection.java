package net.caramel.sk.modules.itemmanager;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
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
		AbstractContainerMenu menu = player.containerMenu;
		dropSlot(player, settings, menu.getCarried(), menu::setCarried);
		Inventory inventory = player.getInventory();
		for (int i = 0, size = inventory.getContainerSize(); i < size; i++) {
			ItemStack stack = inventory.getItem(i);
			if (stack.isEmpty() || !settings.isProtected(stack)) continue;
			inventory.setItem(i, ItemStack.EMPTY);
			spawnReserved(player, stack);
		}
		dropPersonalSlots(player, settings, player.inventoryMenu);
		if (menu != player.inventoryMenu && ItemLimits.isPersonal(menu)) dropPersonalSlots(player, settings, menu);
	}

	private static void dropPersonalSlots(Player player, ItemManagerSettings settings, AbstractContainerMenu menu) {
		for (Slot slot : menu.slots) {
			if (ItemLimits.kind(menu, slot, player) != ItemLimits.SlotKind.HELD) continue;
			ItemStack stack = slot.getItem();
			if (stack.isEmpty() || !settings.isProtected(stack)) continue;
			slot.set(ItemStack.EMPTY);
			spawnReserved(player, stack);
		}
	}

	private static void dropSlot(Player player, ItemManagerSettings settings, ItemStack stack, java.util.function.Consumer<ItemStack> clear) {
		if (stack.isEmpty() || !settings.isProtected(stack)) return;
		clear.accept(ItemStack.EMPTY);
		spawnReserved(player, stack);
	}

	private static void spawnReserved(Player player, ItemStack stack) {
		ItemEntity drop = player.createItemStackToDrop(stack, true, false);
		if (drop == null) return;
		drop.setTarget(player.getUUID());
		player.level().addFreshEntity(drop);
	}
}
