package net.caramel.sphinx.modules.itemmanager;

import net.caramel.sphinx.modules.itemmanager.ItemLimits.Location;
import net.caramel.sphinx.modules.itemmanager.ItemLimits.SlotKind;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import java.util.List;
import java.util.Map;

/**
 * Applies caps to one menu click or player interaction. It records the player's counted locations and the
 * menu's slots, lets vanilla run, then puts back whatever went over a cap: into the storage slot it came
 * from, or, for a completed craft, trade or interaction, at the player's feet. Only a plain menu click is
 * ever undone, because nothing else it touched has left the menu.
 */
public final class ClickGuard {
	/** The click in progress, so the shift-click loop can stop after its first overflow. Server thread only. */
	private static ClickGuard current;

	private final AbstractContainerMenu menu;
	private final Player player;
	private final boolean resultClick;
	private final ItemManagerSettings settings;
	private final Map<Item, Integer> caps;
	private final List<Location> locations;
	private final ItemStack[] heldBefore;
	private final ItemStack[] slotsBefore;
	private final Map<Item, Long> countsBefore;

	private ClickGuard(AbstractContainerMenu menu, int slotIndex, Player player, boolean produces) {
		this.menu = menu;
		this.player = player;
		this.settings = ItemManagerModule.settings();
		this.caps = ItemLimits.caps(settings);
		this.locations = ItemLimits.locations(player);
		this.heldBefore = new ItemStack[locations.size()];
		for (int i = 0; i < heldBefore.length; i++) heldBefore[i] = locations.get(i).get().copy();
		this.slotsBefore = new ItemStack[menu.slots.size()];
		for (int i = 0; i < slotsBefore.length; i++) slotsBefore[i] = menu.slots.get(i).getItem().copy();
		this.countsBefore = ItemLimits.held(locations, caps, settings);
		this.resultClick = produces || slotIndex >= 0 && slotIndex < menu.slots.size()
				&& ItemLimits.kind(menu, menu.slots.get(slotIndex), player) == SlotKind.RESULT;
	}

	// A custom backing container could refill the source slot during a shift-click.
	private static boolean isPlainChest(AbstractContainerMenu menu) {
		if (menu.getClass() != ChestMenu.class) return false;
		Class<?> storage = ((ChestMenu) menu).getContainer().getClass();
		return storage == ChestBlockEntity.class || storage == BarrelBlockEntity.class;
	}

	/** Runs {@code click} under the caps. */
	public static void clicked(AbstractContainerMenu menu, int slotIndex, ContainerInput input, Player player, Runnable click) {
		if (current != null || !ItemLimits.applies(player) || player.containerMenu != menu) {
			click.run();
			return;
		}
		// Vanilla chest quick moves transfer only the selected stack. Custom menus (including
		// Locksmith), partial transfers and other click types still need the full rollback guard.
		if (input == ContainerInput.QUICK_MOVE && isPlainChest(menu)
				&& slotIndex >= 0 && slotIndex < menu.slots.size()) {
			Slot slot = menu.slots.get(slotIndex);
			ItemStack stack = slot.getItem();
			if (slot.container == player.getInventory() || stack.isEmpty()) {
				click.run();
				return;
			}
			int allowed = ItemLimits.allowedUnits((ServerPlayer) player, stack).orElse(stack.getCount());
			if (allowed == 0) return;
			if (allowed >= stack.getCount()) {
				click.run();
				return;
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
		Map<Item, Long> now = ItemLimits.held(guard.locations, guard.caps, guard.settings);
		for (Item item : now.keySet()) {
			if (guard.excess(item, now) > 0) return true;
		}
		return false;
	}

	/** How far {@code item} went past what the click was allowed to add. */
	private long excess(Item item, Map<Item, Long> now) {
		long before = countsBefore.getOrDefault(item, 0L);
		long gain = now.getOrDefault(item, 0L) - before;
		long allowed = Math.max(0, caps.get(item) - before);
		return Math.max(0, gain - allowed);
	}

	private void settle() {
		Map<Item, Long> now = ItemLimits.held(locations, caps, settings);
		for (Item item : caps.keySet()) {
			long excess = excess(item, now);
			if (excess == 0) continue;
			excess -= returnToStorage(item, excess);
			if (resultClick) {
				// The result already left its source, so restoring the ingredients would duplicate it.
				dropGains(item, excess);
			} else if (excess > 0) {
				undo();
				return;
			}
		}
	}

	/** Moves up to {@code excess} items back to the storage slots that lost them. Returns how many moved. */
	private long returnToStorage(Item item, long excess) {
		long moved = 0;
		for (int i = 0; i < slotsBefore.length && moved < excess; i++) {
			Slot slot = menu.slots.get(i);
			ItemStack before = slotsBefore[i];
			if (!before.is(item) || ItemLimits.kind(menu, slot, player) != SlotKind.STORAGE) continue;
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
		long dropped = 0;
		for (int i = 0; i < heldBefore.length && dropped < excess; i++) {
			Location location = locations.get(i);
			ItemStack after = location.get();
			if (after.isEmpty()) continue;
			ItemStack before = heldBefore[i];
			int gained = ItemStack.isSameItemSameComponents(before, after) ? after.getCount() - before.getCount() : after.getCount();
			if (gained <= 0) continue;
			if (after.is(item)) {
				int amount = (int) Math.min(gained, excess - dropped);
				ItemLimits.dropAtFeet(player, after.split(amount));
				dropped += amount;
			} else {
				long each = ItemLimits.perUnit(after, caps, settings).getOrDefault(item, 0L);
				if (each == 0) continue;
				int units = (int) Math.min(gained, (excess - dropped + each - 1) / each);
				ItemLimits.dropAtFeet(player, after.split(units));
				dropped += units * each;
			}
			if (after.isEmpty()) location.set(ItemStack.EMPTY);
		}
		return dropped;
	}

	/** How many items like {@code like} the click added to counted locations. */
	private int available(ItemStack like) {
		int total = 0;
		for (int i = 0; i < heldBefore.length; i++) {
			ItemStack after = locations.get(i).get();
			if (!ItemStack.isSameItemSameComponents(after, like)) continue;
			ItemStack before = heldBefore[i];
			total += Math.max(0, ItemStack.isSameItemSameComponents(before, after) ? after.getCount() - before.getCount() : after.getCount());
		}
		return total;
	}

	/** Removes up to {@code amount} items like {@code like} from what the click added to counted locations. */
	private int takeGained(ItemStack like, int amount) {
		int taken = 0;
		for (int i = 0; i < heldBefore.length && taken < amount; i++) {
			Location location = locations.get(i);
			ItemStack after = location.get();
			if (!ItemStack.isSameItemSameComponents(after, like)) continue;
			ItemStack before = heldBefore[i];
			int gained = ItemStack.isSameItemSameComponents(before, after) ? after.getCount() - before.getCount() : after.getCount();
			int take = Math.min(gained, amount - taken);
			if (take <= 0) continue;
			after.shrink(take);
			if (after.isEmpty()) location.set(ItemStack.EMPTY);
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
		for (int i = 0; i < heldBefore.length; i++) {
			Location location = locations.get(i);
			if (!ItemStack.matches(location.get(), heldBefore[i])) location.set(heldBefore[i].copy());
		}
	}
}
