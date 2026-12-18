package net.caramel.sphinx.modules.itemmanager;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.BeaconMenu;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.ItemCombinerMenu;
import net.minecraft.world.inventory.LoomMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.inventory.MerchantResultSlot;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.Predicate;

/**
 * Survival possession limits. Counts are derived from what the player holds right now, so a reload,
 * reconnect or return from creative needs no bookkeeping and nothing is ever removed to enforce a cap.
 */
public final class ItemLimits {
	/** How a menu slot relates to the player's possessions. */
	enum SlotKind {
		/** The player's own inventory slot, counted through the inventory itself. */
		INVENTORY,
		/** A temporary personal slot, such as a crafting grid, whose items return to the player on close. */
		HELD,
		/** A preview of a result that is created when taken. */
		RESULT,
		/** World storage such as a chest, furnace or shop display. Never counted. */
		STORAGE
	}

	private static ItemManagerSettings cachedFor;
	private static Map<Item, Integer> cachedCaps = Map.of();

	private ItemLimits() {
	}

	/** The capped items of the active settings, resolved against the item registry. Server thread only. */
	static Map<Item, Integer> caps(ItemManagerSettings settings) {
		if (settings != cachedFor) {
			Map<Item, Integer> caps = new IdentityHashMap<>();
			settings.rules().forEach((id, rule) -> rule.limit().ifPresent(limit ->
					BuiltInRegistries.ITEM.getOptional(id).ifPresent(item -> caps.put(item, limit))));
			cachedCaps = caps;
			cachedFor = settings;
		}
		return cachedCaps;
	}

	/** True when caps apply to this player: Item Manager is on, some item is capped and the player is in survival or adventure. */
	public static boolean applies(Player player) {
		return ItemManagerModule.limitsApply() && player instanceof ServerPlayer serverPlayer
				&& serverPlayer.gameMode.isSurvival() && !serverPlayer.isSpectator();
	}

	// --- Counting -------------------------------------------------------------------------------

	/** Adds the capped items in {@code units} copies of {@code stack}, including counted container contents. */
	static void addContents(ItemInstance stack, long units, Map<Item, Integer> caps, ItemManagerSettings settings, Map<Item, Long> into) {
		if (stack.count() <= 0 || units == 0) return;
		Item item = stack.typeHolder().value();
		long each = units * stack.count();
		if (caps.containsKey(item)) into.merge(item, each, Long::sum);
		// Stored stacks are read in place: copying every stack in every box made counting ten times slower.
		if (settings.countBundles()) {
			BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
			if (bundle != null) {
				for (ItemStackTemplate inner : bundle.items()) addContents(inner, each, caps, settings, into);
			}
		}
		if (settings.countShulkers()) {
			ItemContainerContents container = stack.get(DataComponents.CONTAINER);
			if (container != null) {
				for (ItemStackTemplate inner : container.nonEmptyItems()) addContents(inner, each, caps, settings, into);
			}
		}
	}

	/** Capped items in one item of {@code stack}: itself and its counted contents. */
	static Map<Item, Long> perUnit(ItemStack stack, Map<Item, Integer> caps, ItemManagerSettings settings) {
		Map<Item, Long> contents = new IdentityHashMap<>();
		addContents(stack.copyWithCount(1), 1, caps, settings, contents);
		return contents;
	}

	static SlotKind kind(AbstractContainerMenu menu, Slot slot, Player player) {
		if (slot.container == player.getInventory()) return SlotKind.INVENTORY;
		if (slot instanceof ResultSlot || slot instanceof MerchantResultSlot || slot.container instanceof ResultContainer
				|| menu instanceof LoomMenu loom && slot == loom.getResultSlot()) {
			return SlotKind.RESULT;
		}
		return isPersonal(menu) ? SlotKind.HELD : SlotKind.STORAGE;
	}

	/** Workstation menus whose input slots belong to the player and return to them when closed. */
	private static boolean isPersonal(AbstractContainerMenu menu) {
		return menu instanceof InventoryMenu || menu instanceof CraftingMenu || menu instanceof ItemCombinerMenu
				|| menu instanceof EnchantmentMenu || menu instanceof GrindstoneMenu || menu instanceof StonecutterMenu
				|| menu instanceof LoomMenu || menu instanceof CartographyTableMenu || menu instanceof MerchantMenu
				|| menu instanceof BeaconMenu;
	}

	/** Every counted location, in a fixed order: the cursor, the inventory, then personal menu slots. */
	static List<Location> locations(Player player) {
		List<Location> locations = new ArrayList<>(64);
		AbstractContainerMenu menu = player.containerMenu;
		locations.add(new Location(menu::getCarried, menu::setCarried));
		Inventory inventory = player.getInventory();
		for (int i = 0; i < inventory.getContainerSize(); i++) {
			int slot = i;
			locations.add(new Location(() -> inventory.getItem(slot), stack -> inventory.setItem(slot, stack)));
		}
		addPersonalSlots(player.inventoryMenu, player, locations);
		if (menu != player.inventoryMenu) addPersonalSlots(menu, player, locations);
		return locations;
	}

	private static void addPersonalSlots(AbstractContainerMenu menu, Player player, List<Location> into) {
		for (Slot slot : menu.slots) {
			if (kind(menu, slot, player) == SlotKind.HELD) into.add(new Location(slot::getItem, slot::set));
		}
	}

	static Map<Item, Long> held(List<Location> locations, Map<Item, Integer> caps, ItemManagerSettings settings) {
		Map<Item, Long> counts = new IdentityHashMap<>();
		for (Location location : locations) addContents(location.get(), 1, caps, settings, counts);
		return counts;
	}

	/** A counted place that holds one stack. */
	record Location(java.util.function.Supplier<ItemStack> getter, java.util.function.Consumer<ItemStack> setter) {
		ItemStack get() {
			return getter.get();
		}

		void set(ItemStack stack) {
			setter.accept(stack);
		}
	}

	// --- Allowance ------------------------------------------------------------------------------

	/** How many items of {@code offer} fit within every cap, given what is held now. Empty when no cap governs it. */
	public static OptionalInt allowedUnits(ServerPlayer player, ItemStack offer) {
		if (offer.isEmpty() || !applies(player)) return OptionalInt.empty();
		ItemManagerSettings settings = ItemManagerModule.settings();
		Map<Item, Integer> caps = caps(settings);
		if ((!settings.countBundles() || !offer.has(DataComponents.BUNDLE_CONTENTS))
				&& (!settings.countShulkers() || !offer.has(DataComponents.CONTAINER))) {
			Item item = offer.getItem();
			Integer cap = caps.get(item);
			if (cap == null) return OptionalInt.empty();
			return OptionalInt.of(Math.min(offer.getCount(), room(player, item, cap, settings)));
		}
		Map<Item, Long> perUnit = perUnit(offer, caps, settings);
		if (perUnit.isEmpty()) return OptionalInt.empty();
		Map<Item, Long> held = held(locations(player), caps, settings);
		return OptionalInt.of(allowedUnits(offer.getCount(), perUnit, held, caps));
	}

	/** A plain offer only needs one count. Stop as soon as the cap is met, even inside a box. */
	private static int room(Player player, Item item, int cap, ItemManagerSettings settings) {
		if (cap == 0) return 0;
		AbstractContainerMenu menu = player.containerMenu;
		int left = remaining(menu.getCarried(), item, cap, settings);
		Inventory inventory = player.getInventory();
		for (int i = 0; left > 0 && i < inventory.getContainerSize(); i++) {
			left = remaining(inventory.getItem(i), item, left, settings);
		}
		if (left > 0) left = personalRoom(player.inventoryMenu, player, item, left, settings);
		if (left > 0 && menu != player.inventoryMenu && isPersonal(menu)) {
			left = personalRoom(menu, player, item, left, settings);
		}
		return left;
	}

	private static int personalRoom(AbstractContainerMenu menu, Player player, Item item, int left, ItemManagerSettings settings) {
		for (Slot slot : menu.slots) {
			if (kind(menu, slot, player) == SlotKind.HELD) {
				left = remaining(slot.getItem(), item, left, settings);
				if (left == 0) break;
			}
		}
		return left;
	}

	static int remaining(ItemInstance stack, Item item, int left, ItemManagerSettings settings) {
		int count = stack.count();
		if (count <= 0) return left;
		if (stack.typeHolder().value() == item) {
			left -= count;
			if (left <= 0) return 0;
		}
		BundleContents bundle = settings.countBundles() ? stack.get(DataComponents.BUNDLE_CONTENTS) : null;
		ItemContainerContents box = settings.countShulkers() ? stack.get(DataComponents.CONTAINER) : null;
		if (bundle == null && box == null) return left;
		// Count one copy of the contents, then account for stacked containers without overflowing.
		int room = left;
		if (bundle != null) {
			for (ItemStackTemplate inner : bundle.items()) {
				room = remaining(inner, item, room, settings);
				if (room == 0) return 0;
			}
		}
		if (box != null) {
			for (ItemStackTemplate inner : box.nonEmptyItems()) {
				room = remaining(inner, item, room, settings);
				if (room == 0) return 0;
			}
		}
		return (int) Math.max(0L, left - (long) count * (left - room));
	}

	/** The largest number of units, up to {@code offered}, whose contents keep every capped item within its cap. */
	static int allowedUnits(int offered, Map<Item, Long> perUnit, Map<Item, Long> held, Map<Item, Integer> caps) {
		long units = offered;
		for (Map.Entry<Item, Long> entry : perUnit.entrySet()) {
			long room = Math.max(0, caps.get(entry.getKey()) - held.getOrDefault(entry.getKey(), 0L));
			units = Math.min(units, room / entry.getValue());
		}
		return (int) units;
	}


	// --- Acquisition paths ----------------------------------------------------------------------

	/**
	 * Ground pickup within the caps. Returns false to let vanilla handle the pickup unchanged. Otherwise
	 * takes what fits and leaves the rest in the entity.
	 */
	public static boolean limitPickup(ItemEntity entity, Player player) {
		if (!applies(player)) return false;
		ItemStack stack = entity.getItem();
		OptionalInt allowed = allowedUnits((ServerPlayer) player, stack);
		if (allowed.isEmpty() || allowed.getAsInt() >= stack.getCount()) return false;
		int units = allowed.getAsInt();
		if (units <= 0) return true;
		Item item = stack.getItem();
		ItemStack part = stack.copyWithCount(units);
		// Inventory.add can insert part of the offer and still return false, so count what it took.
		player.getInventory().add(part);
		int taken = units - part.getCount();
		if (taken <= 0) return true;
		ItemStack remaining = stack.copyWithCount(stack.getCount() - taken);
		player.take(entity, taken);
		entity.setItem(remaining);
		player.awardStat(net.minecraft.stats.Stats.ITEM_PICKED_UP.get(item), taken);
		player.onItemPickup(entity);
		return true;
	}

	/**
	 * Wraps {@code Inventory.add} where a completed result or award is delivered. Adds what fits within the
	 * caps and returns false when anything is left, so the caller drops the rest or leaves it at its source.
	 */
	public static boolean deliver(Player player, ItemStack stack, Predicate<ItemStack> add) {
		if (!applies(player)) return add.test(stack);
		OptionalInt allowed = allowedUnits((ServerPlayer) player, stack);
		if (allowed.isEmpty() || allowed.getAsInt() >= stack.getCount()) return add.test(stack);
		int units = allowed.getAsInt();
		if (units > 0) {
			ItemStack part = stack.split(units);
			add.test(part);
			stack.grow(part.getCount());
		}
		return stack.isEmpty();
	}

	/** True when the caps let the player take one of {@code stack}. */
	public static boolean mayTake(Player player, ItemStack stack) {
		if (stack.isEmpty() || !applies(player)) return true;
		OptionalInt allowed = allowedUnits((ServerPlayer) player, stack);
		return allowed.isEmpty() || allowed.getAsInt() >= 1;
	}

	/**
	 * {@code ItemUtils.createFilledResult} within the caps: the used item is consumed once, what fits is
	 * delivered, and the rest drops at the player's feet.
	 */
	public static ItemStack filledResult(ItemStack used, Player player, ItemStack result, java.util.function.Supplier<ItemStack> vanilla) {
		if (!applies(player)) return vanilla.get();
		int allowed = allowedUnits((ServerPlayer) player, result).orElse(result.getCount());
		if (allowed >= result.getCount()) return vanilla.get();
		used.consume(1, player);
		// Split a copy: vanilla still reads the original result afterwards, for example for advancements.
		ItemStack excess = result.copy();
		ItemStack delivered = excess.split(allowed);
		dropAtFeet(player, excess);
		if (used.isEmpty()) return delivered;
		if (!delivered.isEmpty() && !player.getInventory().add(delivered)) dropAtFeet(player, delivered);
		return used;
	}

	/** Drops {@code stack} at the player's feet as an ordinary item that anyone may pick up. */
	public static void dropAtFeet(Player player, ItemStack stack) {
		if (stack.isEmpty()) return;
		ItemEntity entity = new ItemEntity(player.level(), player.getX(), player.getY(), player.getZ(), stack, 0, 0, 0);
		entity.setDefaultPickUpDelay();
		player.level().addFreshEntity(entity);
	}
}
