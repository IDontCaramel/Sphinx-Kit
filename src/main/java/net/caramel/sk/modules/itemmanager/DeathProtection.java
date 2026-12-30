package net.caramel.sk.modules.itemmanager;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.UUID;

/**
 * Drops items in protected categories on death reserved for the player who died, until {@link #RESERVED_TICKS}.
 * Vanilla's item target stops other players and is saved with the item. Mixins make mobs and hoppers respect it too.
 */
public final class DeathProtection {
	/** The item age at which anyone may take a drop: 4 minutes, which leaves 1 minute before vanilla despawns it. */
	public static final int RESERVED_TICKS = 4 * 60 * 20;

	/** Marks a reserved death drop with an ID shared by all drops from the same death. */
	public static final AttachmentType<UUID> DEATH = AttachmentRegistry.createPersistent(
			Identifier.fromNamespaceAndPath("sphinx-kit", "death"), UUIDUtil.CODEC);

	/** Implemented by every item entity. */
	public interface Reservable {
		/** True while Item Manager is on and only one player may pick the item up. */
		boolean sk$isReserved();
	}

	private DeathProtection() {
	}

	/** Loads this class, which registers {@link #DEATH}. Fabric drops saved attachments that are not registered when a chunk loads. */
	static void init() {
	}

	/**
	 * Drops the protected items reserved for {@code player}, including those on the cursor and in crafting slots,
	 * which vanilla would drop unreserved when the menu closes. Vanilla then drops whatever is left.
	 */
	public static void dropProtected(Player player) {
		ItemManagerSettings settings = ItemManagerModule.settings();
		if (settings == null || settings.protectedCategories().isEmpty()) return;
		UUID death = UUID.randomUUID();
		AbstractContainerMenu menu = player.containerMenu;
		dropSlot(player, settings, death, menu.getCarried(), menu::setCarried);
		Inventory inventory = player.getInventory();
		for (int i = 0, size = inventory.getContainerSize(); i < size; i++) {
			ItemStack stack = inventory.getItem(i);
			if (stack.isEmpty() || !settings.isProtected(stack)) continue;
			inventory.setItem(i, ItemStack.EMPTY);
			spawnReserved(player, death, stack);
		}
		dropPersonalSlots(player, settings, death, player.inventoryMenu);
		if (menu != player.inventoryMenu && ItemLimits.isPersonal(menu)) dropPersonalSlots(player, settings, death, menu);
	}

	private static void dropPersonalSlots(Player player, ItemManagerSettings settings, UUID death, AbstractContainerMenu menu) {
		for (Slot slot : menu.slots) {
			if (ItemLimits.kind(menu, slot, player) != ItemLimits.SlotKind.HELD) continue;
			ItemStack stack = slot.getItem();
			if (stack.isEmpty() || !settings.isProtected(stack)) continue;
			slot.set(ItemStack.EMPTY);
			spawnReserved(player, death, stack);
		}
	}

	private static void dropSlot(Player player, ItemManagerSettings settings, UUID death, ItemStack stack, java.util.function.Consumer<ItemStack> clear) {
		if (stack.isEmpty() || !settings.isProtected(stack)) return;
		clear.accept(ItemStack.EMPTY);
		spawnReserved(player, death, stack);
	}

	private static void spawnReserved(Player player, UUID death, ItemStack stack) {
		ItemEntity drop = player.createItemStackToDrop(stack, true, false);
		if (drop == null) return;
		drop.setTarget(player.getUUID());
		drop.setAttached(DEATH, death);
		player.level().addFreshEntity(drop);
	}
}
