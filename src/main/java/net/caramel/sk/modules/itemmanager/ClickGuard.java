package net.caramel.sk.modules.itemmanager;

import net.caramel.sk.modules.itemmanager.ItemLimits.CapTable;
import net.caramel.sk.modules.itemmanager.ItemLimits.SlotKind;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.DispenserMenu;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.PlayerEnderChestContainer;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Applies caps to one menu click or player interaction. It records the player's counted locations and the
 * menu's slots, lets vanilla run, then puts back whatever went over a cap: into the storage slot it came
 * from, or, for a completed craft, trade or interaction, at the player's feet. Only a plain menu click is
 * ever undone, because nothing else it touched has left the menu.
 */
public final class ClickGuard {
	private static final Slot[] NO_SLOTS = new Slot[0];

	/** The click in progress, so the shift-click loop can stop after its first overflow. Server thread only. */
	private static ClickGuard current;

	private final AbstractContainerMenu menu;
	private final Player player;
	private final Inventory inventory;
	private final int invSize;
	private final Slot[] personalSlots;
	private final boolean resultClick;
	private final ItemManagerSettings settings;
	private final CapTable caps;
	private final long[] countsBefore;
	private final long[] countsScratch;
	/**
	 * Indexed as: [0] = carried, [1..invSize] = inventory, [invSize+1..] = personalSlots.
	 * For {@code resultClick}, null entries mean the slot held neither a capped item nor a counted container.
	 */
	private final ItemStack[] heldBefore;
	/** Null when no storage slots exist or full rollback is not needed. */
	private final ItemStack[] slotsBefore;

	private ClickGuard(AbstractContainerMenu menu, int slotIndex, Player player, boolean produces) {
		this.menu = menu;
		this.player = player;
		this.inventory = player.getInventory();
		this.invSize = inventory.getContainerSize();
		this.settings = ItemManagerModule.settings();
		this.caps = ItemManagerModule.capTable();
		this.countsBefore = new long[caps.size()];
		this.countsScratch = new long[caps.size()];
		this.resultClick = produces || slotIndex >= 0 && slotIndex < menu.slots.size()
				&& ItemLimits.kind(menu, menu.slots.get(slotIndex), player) == SlotKind.RESULT;
		this.personalSlots = collectPersonalSlots(menu, player, inventory);

		int heldTotal = 1 + invSize + personalSlots.length;
		if (resultClick) {
			// resultClick never calls undo(), so only slots holding capped items or counted containers need a before copy.
			this.heldBefore = snapshotSparseHeld(heldTotal);
			this.slotsBefore = ItemLimits.isPersonal(menu) ? null : snapshotSparseStorage();
		} else {
			this.heldBefore = snapshotFullHeld(heldTotal);
			this.slotsBefore = snapshotFullMenuSlots();
		}
	}

	private static Slot[] collectPersonalSlots(AbstractContainerMenu menu, Player player, Inventory inventory) {
		List<Slot> found = null;
		found = addPersonal(player.inventoryMenu, player, inventory, found);
		if (menu != player.inventoryMenu && ItemLimits.isPersonal(menu)) {
			found = addPersonal(menu, player, inventory, found);
		}
		return found == null ? NO_SLOTS : found.toArray(NO_SLOTS);
	}

	private static List<Slot> addPersonal(AbstractContainerMenu menu, Player player, Inventory inventory, List<Slot> into) {
		for (int i = 0, size = menu.slots.size(); i < size; i++) {
			Slot slot = menu.slots.get(i);
			if (slot.container != inventory && ItemLimits.kind(menu, slot, player) == SlotKind.HELD) {
				if (into == null) into = new ArrayList<>(8);
				into.add(slot);
			}
		}
		return into;
	}

	private ItemStack[] snapshotSparseHeld(int heldTotal) {
		ItemStack[] sparse = null;
		ItemStack carried = menu.getCarried();
		if (!carried.isEmpty() && ItemLimits.countAndCheckSnapshot(carried, caps, settings, countsBefore)) {
			sparse = new ItemStack[heldTotal];
			sparse[0] = carried.copy();
		}
		for (int i = 0; i < invSize; i++) {
			ItemStack stack = inventory.getItem(i);
			if (!stack.isEmpty() && ItemLimits.countAndCheckSnapshot(stack, caps, settings, countsBefore)) {
				if (sparse == null) sparse = new ItemStack[heldTotal];
				sparse[1 + i] = stack.copy();
			}
		}
		for (int i = 0; i < personalSlots.length; i++) {
			ItemStack stack = personalSlots[i].getItem();
			if (!stack.isEmpty() && ItemLimits.countAndCheckSnapshot(stack, caps, settings, countsBefore)) {
				if (sparse == null) sparse = new ItemStack[heldTotal];
				sparse[1 + invSize + i] = stack.copy();
			}
		}
		return sparse;
	}

	private ItemStack[] snapshotSparseStorage() {
		ItemStack[] sparse = null;
		for (int i = 0, size = menu.slots.size(); i < size; i++) {
			Slot slot = menu.slots.get(i);
			if (slot.container == inventory || ItemLimits.kind(menu, slot, player) != SlotKind.STORAGE) continue;
			ItemStack stack = slot.getItem();
			if (!stack.isEmpty() && caps.indexOf(stack.getItem()) >= 0) {
				if (sparse == null) sparse = new ItemStack[size];
				sparse[i] = stack.copy();
			}
		}
		return sparse;
	}

	private ItemStack[] snapshotFullHeld(int heldTotal) {
		ItemStack[] full = new ItemStack[heldTotal];
		ItemStack carried = menu.getCarried();
		full[0] = carried.copy();
		ItemLimits.countInto(carried, 1L, caps, settings, countsBefore);
		for (int i = 0; i < invSize; i++) {
			ItemStack stack = inventory.getItem(i);
			full[1 + i] = stack.copy();
			ItemLimits.countInto(stack, 1L, caps, settings, countsBefore);
		}
		for (int i = 0; i < personalSlots.length; i++) {
			ItemStack stack = personalSlots[i].getItem();
			full[1 + invSize + i] = stack.copy();
			ItemLimits.countInto(stack, 1L, caps, settings, countsBefore);
		}
		return full;
	}

	private ItemStack[] snapshotFullMenuSlots() {
		int size = menu.slots.size();
		ItemStack[] full = new ItemStack[size];
		for (int i = 0; i < size; i++) full[i] = menu.slots.get(i).getItem().copy();
		return full;
	}

	// Custom backing containers (such as Locksmith's BuyScreenHandler) could refill slots or run side effects.
	private static boolean isPlainStorage(AbstractContainerMenu menu) {
		Class<?> type = menu.getClass();
		if (type == ChestMenu.class) {
			Class<?> storage = ((ChestMenu) menu).getContainer().getClass();
			return storage == ChestBlockEntity.class || storage == BarrelBlockEntity.class
					|| storage == PlayerEnderChestContainer.class || storage == CompoundContainer.class;
		}
		return type == ShulkerBoxMenu.class || type == HopperMenu.class || type == DispenserMenu.class;
	}

	/** Runs {@code click} under the caps. */
	public static void clicked(AbstractContainerMenu menu, int slotIndex, int buttonNum, ContainerInput input, Player player, Runnable click) {
		if (current != null || !ItemLimits.applies(player) || player.containerMenu != menu) {
			click.run();
			return;
		}
		ItemManagerSettings settings = ItemManagerModule.settings();
		CapTable caps = ItemManagerModule.capTable();
		// Moving items inside InventoryMenu (excluding the crafting result slot) cannot add items when containers are counted.
		if (menu.getClass() == InventoryMenu.class && slotIndex != InventoryMenu.RESULT_SLOT
				&& settings.countBundles() && settings.countShulkers()) {
			click.run();
			return;
		}
		if (isPlainStorage(menu)) {
			if (input == ContainerInput.THROW) {
				click.run();
				return;
			}
			// Only start/add drag packets are guaranteed read-only; the end packet (header == 2) can delegate to PICKUP.
			if (input == ContainerInput.QUICK_CRAFT) {
				if (AbstractContainerMenu.getQuickcraftHeader(buttonNum) != 2) {
					click.run();
					return;
				}
			} else if (input == ContainerInput.PICKUP_ALL) {
				ItemStack carried = menu.getCarried();
				if (carried.isEmpty() || (!ItemLimits.containsAnyCapped(carried, caps, settings)
						&& !ItemLimits.mayGainFromUncountedContainer(carried, settings))) {
					click.run();
					return;
				}
			} else if (slotIndex >= 0 && slotIndex < menu.slots.size()) {
				Slot slot = menu.slots.get(slotIndex);
				ItemStack stack = slot.getItem();
				if (input == ContainerInput.QUICK_MOVE) {
					if (slot.container == player.getInventory() || stack.isEmpty()
							|| !ItemLimits.containsAnyCapped(stack, caps, settings)) {
						click.run();
						return;
					}
					int allowed = ItemLimits.allowedUnits((ServerPlayer) player, stack).orElse(stack.getCount());
					if (allowed == 0) return;
					if (allowed >= stack.getCount()) {
						click.run();
						return;
					}
				} else if (input == ContainerInput.PICKUP) {
					ItemStack carried = menu.getCarried();
					if (!ItemLimits.mayGainFromUncountedContainer(stack, settings)
							&& !ItemLimits.mayGainFromUncountedContainer(carried, settings)
							&& (slot.container == player.getInventory()
							|| !ItemLimits.containsAnyCapped(stack, caps, settings))) {
						click.run();
						return;
					}
				} else if (input == ContainerInput.SWAP) {
					if (slot.container == player.getInventory()
							|| !ItemLimits.containsAnyCapped(stack, caps, settings)) {
						click.run();
						return;
					}
				}
			}
		}
		ClickGuard guard = new ClickGuard(menu, slotIndex, player, false);
		current = guard;
		try {
			click.run();
		} finally {
			current = null;
		}
		guard.settle();
	}

	/**
	 * Runs a player interaction that may hand the player items by any route: a block or entity use, a
	 * finished item use, or a menu button. Excess returns to the storage slot it left or drops at the feet.
	 */
	public static <T> T produced(Player player, java.util.function.Supplier<T> action) {
		if (current != null || !ItemLimits.applies(player)) return action.get();
		ClickGuard guard = new ClickGuard(player.containerMenu, -1, player, true);
		current = guard;
		T result;
		try {
			result = action.get();
		} finally {
			current = null;
		}
		guard.settle();
		return result;
	}

	/** True when the click in progress already took some item past its cap, which ends a shift-click loop. */
	public static boolean overflowed() {
		ClickGuard guard = current;
		if (guard == null) return false;
		long[] now = guard.recountHeld();
		for (int i = 0; i < now.length; i++) {
			if (guard.excess(i, now) > 0L) return true;
		}
		return false;
	}

	private long[] recountHeld() {
		Arrays.fill(countsScratch, 0L);
		ItemLimits.countInto(menu.getCarried(), 1L, caps, settings, countsScratch);
		for (int i = 0; i < invSize; i++) {
			ItemLimits.countInto(inventory.getItem(i), 1L, caps, settings, countsScratch);
		}
		for (Slot slot : personalSlots) {
			ItemLimits.countInto(slot.getItem(), 1L, caps, settings, countsScratch);
		}
		return countsScratch;
	}

	/** How far capped item {@code idx} went past what the click was allowed to add. */
	private long excess(int idx, long[] now) {
		long before = countsBefore[idx];
		long gain = now[idx] - before;
		if (gain <= 0L) return 0L;
		long allowed = Math.max(0L, caps.limitAt(idx) - before);
		return Math.max(0L, gain - allowed);
	}

	private void settle() {
		long[] now = recountHeld();
		for (int i = 0; i < now.length; i++) {
			long excess = excess(i, now);
			if (excess == 0L) continue;
			Item item = caps.itemAt(i);
			if (slotsBefore != null) excess -= returnToStorage(item, excess);
			if (resultClick) {
				// The result already left its source, so restoring the ingredients would duplicate it.
				dropGains(item, excess);
			} else if (excess > 0L) {
				undo();
				return;
			}
		}
	}

	private int heldCount() {
		return 1 + invSize + personalSlots.length;
	}

	private ItemStack getHeld(int index) {
		if (index == 0) return menu.getCarried();
		if (index <= invSize) return inventory.getItem(index - 1);
		return personalSlots[index - 1 - invSize].getItem();
	}

	private void setHeld(int index, ItemStack stack) {
		if (index == 0) menu.setCarried(stack);
		else if (index <= invSize) inventory.setItem(index - 1, stack);
		else personalSlots[index - 1 - invSize].set(stack);
	}

	private ItemStack heldBeforeAt(int index) {
		if (heldBefore == null) return ItemStack.EMPTY;
		ItemStack stack = heldBefore[index];
		return stack == null ? ItemStack.EMPTY : stack;
	}

	/** Moves up to {@code excess} items back to the storage slots that lost them. Returns how many moved. */
	private long returnToStorage(Item item, long excess) {
		long moved = 0L;
		for (int i = 0; i < slotsBefore.length && moved < excess; i++) {
			ItemStack before = slotsBefore[i];
			if (before == null || !before.is(item)) continue;
			Slot slot = menu.slots.get(i);
			if (ItemLimits.kind(menu, slot, player) != SlotKind.STORAGE) continue;
			ItemStack after = slot.getItem();
			if (!after.isEmpty() && !ItemStack.isSameItemSameComponents(after, before)) continue;
			int lost = before.getCount() - after.getCount();
			int want = (int) Math.min(lost, Math.min(excess - moved, available(before)));
			if (want <= 0) continue;
			// Write the slot first and check it: some containers, such as a lectern, ignore writes.
			int had = after.isEmpty() ? 0 : after.getCount();
			if (after.isEmpty()) slot.set(before.copyWithCount(want));
			else {
				after.grow(want);
				slot.setChanged();
			}
			ItemStack now = slot.getItem();
			int stored = ItemStack.isSameItemSameComponents(now, before) ? now.getCount() - had : 0;
			if (stored != want) {
				if (stored > 0) now.shrink(stored);
				continue;
			}
			moved += takeGained(before, want);
		}
		return moved;
	}

	/**
	 * Drops up to {@code excess} of what the click or interaction added at the player's feet. A location
	 * gained when its stack grew, or when it now holds a different stack: a recipe remainder, a filled
	 * bundle. Returns how many of {@code item} left.
	 */
	private long dropGains(Item item, long excess) {
		long dropped = 0L;
		int count = heldCount();
		for (int i = 0; i < count && dropped < excess; i++) {
			ItemStack after = getHeld(i);
			if (after.isEmpty()) continue;
			ItemStack before = heldBeforeAt(i);
			int gained = !before.isEmpty() && ItemStack.isSameItemSameComponents(before, after)
					? after.getCount() - before.getCount() : after.getCount();
			if (gained <= 0) continue;
			if (after.is(item)) {
				int amount = (int) Math.min(gained, excess - dropped);
				ItemLimits.dropAtFeet(player, after.split(amount));
				dropped += amount;
			} else {
				long each = ItemLimits.countItemPerUnit(after, item, settings);
				if (each == 0L) continue;
				int units = (int) Math.min(gained, (excess - dropped + each - 1) / each);
				ItemLimits.dropAtFeet(player, after.split(units));
				dropped += units * each;
			}
			if (after.isEmpty()) setHeld(i, ItemStack.EMPTY);
		}
		return dropped;
	}

	/** How many items like {@code like} the click added to counted locations. */
	private int available(ItemStack like) {
		int total = 0;
		int count = heldCount();
		for (int i = 0; i < count; i++) {
			ItemStack after = getHeld(i);
			if (!ItemStack.isSameItemSameComponents(after, like)) continue;
			ItemStack before = heldBeforeAt(i);
			total += Math.max(0, !before.isEmpty() && ItemStack.isSameItemSameComponents(before, after)
					? after.getCount() - before.getCount() : after.getCount());
		}
		return total;
	}

	/** Removes up to {@code amount} items like {@code like} from what the click added to counted locations. */
	private int takeGained(ItemStack like, int amount) {
		int taken = 0;
		int count = heldCount();
		for (int i = 0; i < count && taken < amount; i++) {
			ItemStack after = getHeld(i);
			if (!ItemStack.isSameItemSameComponents(after, like)) continue;
			ItemStack before = heldBeforeAt(i);
			int gained = !before.isEmpty() && ItemStack.isSameItemSameComponents(before, after)
					? after.getCount() - before.getCount() : after.getCount();
			int take = Math.min(gained, amount - taken);
			if (take <= 0) continue;
			after.shrink(take);
			if (after.isEmpty()) setHeld(i, ItemStack.EMPTY);
			taken += take;
		}
		return taken;
	}

	/** Restores every slot and counted location to its state before the click. */
	private void undo() {
		for (int i = 0; i < slotsBefore.length; i++) {
			Slot slot = menu.slots.get(i);
			if (!ItemStack.matches(slot.getItem(), slotsBefore[i])) slot.set(slotsBefore[i].copy());
		}
		int count = heldCount();
		for (int i = 0; i < count; i++) {
			if (!ItemStack.matches(getHeld(i), heldBefore[i])) setHeld(i, heldBefore[i].copy());
		}
	}
}
