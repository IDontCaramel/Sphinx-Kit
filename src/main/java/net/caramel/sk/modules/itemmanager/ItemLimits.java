package net.caramel.sk.modules.itemmanager;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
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
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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

	/** Dense index of capped items plus prototype container flags in one O(1) lookup per item. */
	static final class CapTable {
		private static final int CAP_MASK = 0x1FFFFFFF;
		private static final int FLAG_BUNDLE = 1 << 29;
		private static final int FLAG_BOX = 1 << 30;
		static final CapTable EMPTY = new CapTable(new Reference2IntOpenHashMap<>(), new Item[0], new int[0], false, false);

		/** Encodes {@code (capIndex + 1)} in low 29 bits and prototype container flags in bits 29..30. 0 = ordinary item. */
		private final Reference2IntOpenHashMap<Item> infoByItem;
		final Item[] items;
		final int[] limits;
		final boolean anyNonEmptyBundle;
		final boolean anyNonEmptyBox;

		private CapTable(Reference2IntOpenHashMap<Item> infoByItem, Item[] items, int[] limits,
				boolean anyNonEmptyBundle, boolean anyNonEmptyBox) {
			this.infoByItem = infoByItem;
			this.infoByItem.defaultReturnValue(0);
			this.items = items;
			this.limits = limits;
			this.anyNonEmptyBundle = anyNonEmptyBundle;
			this.anyNonEmptyBox = anyNonEmptyBox;
		}

		static CapTable build(ItemManagerSettings settings) {
			return build(settings, prototypes());
		}

		static CapTable build(ItemManagerSettings settings, ContainerPrototypes proto) {
			if (!settings.hasLimits()) return EMPTY;
			Reference2IntOpenHashMap<Item> info = new Reference2IntOpenHashMap<>();
			info.defaultReturnValue(0);
			List<Item> itemList = new ArrayList<>();
			int[] limitBuf = new int[settings.rules().size()];
			int count = 0;
			for (var entry : settings.rules().entrySet()) {
				OptionalInt limit = entry.getValue().limit();
				if (limit.isEmpty()) continue;
				Item item = BuiltInRegistries.ITEM.getOptional(entry.getKey()).orElse(null);
				if (item == null) continue;
				int cap = limit.getAsInt();
				int flags = count + 1;
				if (proto.bundles.contains(item)) flags |= FLAG_BUNDLE;
				if (proto.boxes.contains(item)) flags |= FLAG_BOX;
				info.put(item, flags);
				itemList.add(item);
				limitBuf[count++] = cap;
			}
			if (count == 0) return EMPTY;
			for (Item item : proto.bundles) {
				info.put(item, info.getInt(item) | FLAG_BUNDLE);
			}
			for (Item item : proto.boxes) {
				info.put(item, info.getInt(item) | FLAG_BOX);
			}
			return new CapTable(info, itemList.toArray(new Item[0]), Arrays.copyOf(limitBuf, count),
					proto.anyNonEmptyBundle, proto.anyNonEmptyBox);
		}

		boolean isEmpty() {
			return items.length == 0;
		}

		int size() {
			return items.length;
		}

		int infoOf(Item item) {
			return infoByItem.getInt(item);
		}

		int indexOf(Item item) {
			return (infoByItem.getInt(item) & CAP_MASK) - 1;
		}

		static int capIndex(int info) {
			return (info & CAP_MASK) - 1;
		}

		static boolean isBundleProto(int info) {
			return (info & FLAG_BUNDLE) != 0;
		}

		static boolean isBoxProto(int info) {
			return (info & FLAG_BOX) != 0;
		}

		int limitAt(int idx) {
			return limits[idx];
		}

		Item itemAt(int idx) {
			return items[idx];
		}
	}

	/** Items whose default prototype carries bundle or container components, built once item components are bound. */
	static final class ContainerPrototypes {
		static final ContainerPrototypes EMPTY = new ContainerPrototypes(new ReferenceOpenHashSet<>(), new ReferenceOpenHashSet<>(), false, false);

		final ReferenceOpenHashSet<Item> bundles;
		final ReferenceOpenHashSet<Item> boxes;
		final boolean anyNonEmptyBundle;
		final boolean anyNonEmptyBox;

		private ContainerPrototypes(ReferenceOpenHashSet<Item> bundles, ReferenceOpenHashSet<Item> boxes,
				boolean anyNonEmptyBundle, boolean anyNonEmptyBox) {
			this.bundles = bundles;
			this.boxes = boxes;
			this.anyNonEmptyBundle = anyNonEmptyBundle;
			this.anyNonEmptyBox = anyNonEmptyBox;
		}

		static ContainerPrototypes tryBuild() {
			// Mod init runs before ReloadableServerResources binds item components; SERVER_STARTED refreshes once bound.
			try {
				Items.AIR.components();
			} catch (NullPointerException notBoundYet) {
				return EMPTY;
			}
			ReferenceOpenHashSet<Item> bundles = new ReferenceOpenHashSet<>();
			ReferenceOpenHashSet<Item> boxes = new ReferenceOpenHashSet<>();
			boolean nonEmptyBundle = false;
			boolean nonEmptyBox = false;
			for (Item item : BuiltInRegistries.ITEM) {
				var proto = item.components();
				BundleContents b = proto.get(DataComponents.BUNDLE_CONTENTS);
				if (b != null) {
					bundles.add(item);
					if (!b.isEmpty()) nonEmptyBundle = true;
				}
				ItemContainerContents c = proto.get(DataComponents.CONTAINER);
				if (c != null) {
					boxes.add(item);
					if (c.size() > 0) nonEmptyBox = true;
				}
			}
			return new ContainerPrototypes(bundles, boxes, nonEmptyBundle, nonEmptyBox);
		}
	}

	private static volatile ContainerPrototypes prototypes;

	static ContainerPrototypes prototypes() {
		ContainerPrototypes current = prototypes;
		if (current != null) return current;
		current = ContainerPrototypes.tryBuild();
		if (current != ContainerPrototypes.EMPTY) prototypes = current;
		return current;
	}

	static void refreshPrototypes() {
		ContainerPrototypes built = ContainerPrototypes.tryBuild();
		if (built != ContainerPrototypes.EMPTY) prototypes = built;
	}

	private ItemLimits() {
	}

	/** True when caps apply to this player: Item Manager is on, some item is capped and the player is in survival or adventure. */
	public static boolean applies(Player player) {
		return ItemManagerModule.limitsApply() && player instanceof ServerPlayer serverPlayer
				&& serverPlayer.gameMode.isSurvival() && !serverPlayer.isSpectator();
	}

	// --- Counting -------------------------------------------------------------------------------

	/** Adds capped items in {@code units} copies of {@code stack} into the dense array {@code into}. */
	static void countInto(ItemStack stack, long units, CapTable caps, ItemManagerSettings settings, long[] into) {
		int count = stack.getCount();
		if (count <= 0 || units == 0) return;
		long each = units * count;
		int idx = caps.indexOf(stack.getItem());
		if (idx >= 0) into[idx] += each;
		if (settings.countBundles() && (caps.anyNonEmptyBundle || stack.hasNonDefault(DataComponents.BUNDLE_CONTENTS))) {
			BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
			if (bundle != null && !bundle.isEmpty()) {
				List<ItemStackTemplate> items = bundle.items();
				for (int i = 0, n = items.size(); i < n; i++) countInto(items.get(i), each, caps, settings, into);
			}
		}
		if (settings.countShulkers() && (caps.anyNonEmptyBox || stack.hasNonDefault(DataComponents.CONTAINER))) {
			ItemContainerContents container = stack.get(DataComponents.CONTAINER);
			if (container != null && container.size() > 0) {
				for (ItemStackTemplate inner : container.nonEmptyItems()) countInto(inner, each, caps, settings, into);
			}
		}
	}

	/**
	 * Single-pass helper for {@link ClickGuard}: counts capped items in {@code stack} into {@code into} and
	 * returns whether {@code stack} must be copied to detect in-place gains.
	 */
	static boolean countAndCheckSnapshot(ItemStack stack, CapTable caps, ItemManagerSettings settings, long[] into) {
		int count = stack.getCount();
		if (count <= 0) return false;
		int info = caps.infoOf(stack.getItem());
		int idx = CapTable.capIndex(info);
		boolean snapshot = idx >= 0;
		if (snapshot) into[idx] += count;
		if (settings.countBundles()) {
			if (stack.hasNonDefault(DataComponents.BUNDLE_CONTENTS)) {
				snapshot = true;
				BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
				if (bundle != null && !bundle.isEmpty()) {
					List<ItemStackTemplate> items = bundle.items();
					for (int i = 0, n = items.size(); i < n; i++) countInto(items.get(i), count, caps, settings, into);
				}
			} else if (CapTable.isBundleProto(info)) {
				snapshot = true;
				if (caps.anyNonEmptyBundle) {
					BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
					if (bundle != null && !bundle.isEmpty()) {
						List<ItemStackTemplate> items = bundle.items();
						for (int i = 0, n = items.size(); i < n; i++) countInto(items.get(i), count, caps, settings, into);
					}
				}
			}
		}
		if (settings.countShulkers()) {
			if (stack.hasNonDefault(DataComponents.CONTAINER)) {
				snapshot = true;
				ItemContainerContents container = stack.get(DataComponents.CONTAINER);
				if (container != null && container.size() > 0) {
					for (ItemStackTemplate inner : container.nonEmptyItems()) countInto(inner, count, caps, settings, into);
				}
			} else if (CapTable.isBoxProto(info)) {
				snapshot = true;
				if (caps.anyNonEmptyBox) {
					ItemContainerContents container = stack.get(DataComponents.CONTAINER);
					if (container != null && container.size() > 0) {
						for (ItemStackTemplate inner : container.nonEmptyItems()) countInto(inner, count, caps, settings, into);
					}
				}
			}
		}
		return snapshot;
	}

	/** Adds capped items in {@code units} copies of {@code stack} into the dense array {@code into}. */
	static void countInto(ItemInstance stack, long units, CapTable caps, ItemManagerSettings settings, long[] into) {
		int count = stack.count();
		if (count <= 0 || units == 0) return;
		long each = units * count;
		int idx = caps.indexOf(stack.typeHolder().value());
		if (idx >= 0) into[idx] += each;
		if (settings.countBundles()) {
			BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
			if (bundle != null && !bundle.isEmpty()) {
				List<ItemStackTemplate> items = bundle.items();
				for (int i = 0, n = items.size(); i < n; i++) countInto(items.get(i), each, caps, settings, into);
			}
		}
		if (settings.countShulkers()) {
			ItemContainerContents container = stack.get(DataComponents.CONTAINER);
			if (container != null && container.size() > 0) {
				for (ItemStackTemplate inner : container.nonEmptyItems()) countInto(inner, each, caps, settings, into);
			}
		}
	}

	/** Counts capped items in a single unit of {@code stack} without copying the stack. Returns true if any capped item was found. */
	static boolean countOneUnit(ItemStack stack, CapTable caps, ItemManagerSettings settings, long[] into) {
		if (stack.isEmpty()) return false;
		boolean found = false;
		int idx = caps.indexOf(stack.getItem());
		if (idx >= 0) {
			into[idx] += 1L;
			found = true;
		}
		if (settings.countBundles()) {
			BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
			if (bundle != null && !bundle.isEmpty()) {
				for (ItemStackTemplate inner : bundle.items()) countInto(inner, 1L, caps, settings, into);
				for (long v : into) if (v > 0) { found = true; break; }
			}
		}
		if (settings.countShulkers()) {
			ItemContainerContents container = stack.get(DataComponents.CONTAINER);
			if (container != null && !container.equals(ItemContainerContents.EMPTY)) {
				for (ItemStackTemplate inner : container.nonEmptyItems()) countInto(inner, 1L, caps, settings, into);
				if (!found) for (long v : into) if (v > 0) { found = true; break; }
			}
		}
		return found;
	}

	/** Counts how many of {@code item} exist in one unit of {@code stack}, including counted containers. */
	static long countItemPerUnit(ItemStack stack, Item item, ItemManagerSettings settings) {
		if (stack.isEmpty()) return 0L;
		long total = stack.is(item) ? 1L : 0L;
		if (settings.countBundles()) {
			BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
			if (bundle != null && !bundle.isEmpty()) {
				for (ItemStackTemplate inner : bundle.items()) total += countItem(inner, 1L, item, settings);
			}
		}
		if (settings.countShulkers()) {
			ItemContainerContents container = stack.get(DataComponents.CONTAINER);
			if (container != null && !container.equals(ItemContainerContents.EMPTY)) {
				for (ItemStackTemplate inner : container.nonEmptyItems()) total += countItem(inner, 1L, item, settings);
			}
		}
		return total;
	}

	private static long countItem(ItemInstance stack, long units, Item item, ItemManagerSettings settings) {
		int count = stack.count();
		if (count <= 0 || units == 0) return 0L;
		long each = units * count;
		long total = stack.typeHolder().value() == item ? each : 0L;
		if (settings.countBundles()) {
			BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
			if (bundle != null && !bundle.isEmpty()) {
				for (ItemStackTemplate inner : bundle.items()) total += countItem(inner, each, item, settings);
			}
		}
		if (settings.countShulkers()) {
			ItemContainerContents container = stack.get(DataComponents.CONTAINER);
			if (container != null && !container.equals(ItemContainerContents.EMPTY)) {
				for (ItemStackTemplate inner : container.nonEmptyItems()) total += countItem(inner, each, item, settings);
			}
		}
		return total;
	}

	/** True when {@code stack} or any counted container inside it holds at least one capped item. */
	static boolean containsAnyCapped(ItemStack stack, CapTable caps, ItemManagerSettings settings) {
		if (stack.isEmpty()) return false;
		if (caps.indexOf(stack.getItem()) >= 0) return true;
		ContainerPrototypes proto = prototypes();
		if (settings.countBundles() && (proto.anyNonEmptyBundle || stack.hasNonDefault(DataComponents.BUNDLE_CONTENTS))) {
			BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
			if (bundle != null && !bundle.isEmpty()) {
				for (ItemStackTemplate inner : bundle.items()) {
					if (containsAnyCapped(inner, caps, settings)) return true;
				}
			}
		}
		if (settings.countShulkers() && (proto.anyNonEmptyBox || stack.hasNonDefault(DataComponents.CONTAINER))) {
			ItemContainerContents container = stack.get(DataComponents.CONTAINER);
			if (container != null && !container.equals(ItemContainerContents.EMPTY)) {
				for (ItemStackTemplate inner : container.nonEmptyItems()) {
					if (containsAnyCapped(inner, caps, settings)) return true;
				}
			}
		}
		return false;
	}

	/** True when {@code stack} or any counted container inside it holds at least one capped item. */
	static boolean containsAnyCapped(ItemInstance stack, CapTable caps, ItemManagerSettings settings) {
		if (stack.count() <= 0) return false;
		if (caps.indexOf(stack.typeHolder().value()) >= 0) return true;
		if (settings.countBundles()) {
			BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
			if (bundle != null && !bundle.isEmpty()) {
				for (ItemStackTemplate inner : bundle.items()) {
					if (containsAnyCapped(inner, caps, settings)) return true;
				}
			}
		}
		if (settings.countShulkers()) {
			ItemContainerContents container = stack.get(DataComponents.CONTAINER);
			if (container != null && !container.equals(ItemContainerContents.EMPTY)) {
				for (ItemStackTemplate inner : container.nonEmptyItems()) {
					if (containsAnyCapped(inner, caps, settings)) return true;
				}
			}
		}
		return false;
	}

	/** True when an uncounted bundle or shulker box could release hidden capped items when interacted with. */
	static boolean mayGainFromUncountedContainer(ItemStack stack, ItemManagerSettings settings) {
		if (stack.isEmpty()) return false;
		ContainerPrototypes proto = prototypes();
		if (!settings.countBundles() && (proto.anyNonEmptyBundle || stack.hasNonDefault(DataComponents.BUNDLE_CONTENTS))) {
			BundleContents bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
			if (bundle != null && !bundle.isEmpty()) return true;
		}
		if (!settings.countShulkers() && (proto.anyNonEmptyBox || stack.hasNonDefault(DataComponents.CONTAINER))) {
			ItemContainerContents container = stack.get(DataComponents.CONTAINER);
			if (container != null && !container.equals(ItemContainerContents.EMPTY)) return true;
		}
		return false;
	}

	/** Counts every capped item across the player's cursor, inventory and personal slots into {@code into}. */
	static void countHeld(Player player, AbstractContainerMenu menu, CapTable caps, ItemManagerSettings settings, long[] into) {
		countInto(menu.getCarried(), 1L, caps, settings, into);
		Inventory inventory = player.getInventory();
		for (int i = 0, size = inventory.getContainerSize(); i < size; i++) {
			countInto(inventory.getItem(i), 1L, caps, settings, into);
		}
		countPersonalSlots(player.inventoryMenu, player, caps, settings, into);
		if (menu != player.inventoryMenu && isPersonal(menu)) {
			countPersonalSlots(menu, player, caps, settings, into);
		}
	}

	private static void countPersonalSlots(AbstractContainerMenu menu, Player player, CapTable caps,
			ItemManagerSettings settings, long[] into) {
		Inventory inventory = player.getInventory();
		for (int i = 0, size = menu.slots.size(); i < size; i++) {
			Slot slot = menu.slots.get(i);
			if (slot.container != inventory && kind(menu, slot, player) == SlotKind.HELD) {
				countInto(slot.getItem(), 1L, caps, settings, into);
			}
		}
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
	static boolean isPersonal(AbstractContainerMenu menu) {
		return menu instanceof InventoryMenu || menu instanceof CraftingMenu || menu instanceof ItemCombinerMenu
				|| menu instanceof EnchantmentMenu || menu instanceof GrindstoneMenu || menu instanceof StonecutterMenu
				|| menu instanceof LoomMenu || menu instanceof CartographyTableMenu || menu instanceof MerchantMenu
				|| menu instanceof BeaconMenu;
	}

	// --- Allowance ------------------------------------------------------------------------------

	/** How many items of {@code offer} fit within every cap, given what is held now. Empty when no cap governs it. */
	public static OptionalInt allowedUnits(ServerPlayer player, ItemStack offer) {
		if (offer.isEmpty() || !applies(player)) return OptionalInt.empty();
		ItemManagerSettings settings = ItemManagerModule.settings();
		CapTable caps = ItemManagerModule.capTable();
		if ((!settings.countBundles() || !offer.has(DataComponents.BUNDLE_CONTENTS))
				&& (!settings.countShulkers() || !offer.has(DataComponents.CONTAINER))) {
			int idx = caps.indexOf(offer.getItem());
			if (idx < 0) return OptionalInt.empty();
			return OptionalInt.of(Math.min(offer.getCount(), room(player, offer.getItem(), caps.limitAt(idx), settings)));
		}
		long[] perUnit = new long[caps.size()];
		if (!countOneUnit(offer, caps, settings, perUnit)) return OptionalInt.empty();
		long[] held = new long[caps.size()];
		countHeld(player, player.containerMenu, caps, settings, held);
		return OptionalInt.of(allowedUnits(offer.getCount(), perUnit, held, caps));
	}

	/** A plain offer only needs one count. Stop as soon as the cap is met, even inside a box. */
	private static int room(Player player, Item item, int cap, ItemManagerSettings settings) {
		if (cap == 0) return 0;
		AbstractContainerMenu menu = player.containerMenu;
		int left = remainingStack(menu.getCarried(), item, cap, settings);
		Inventory inventory = player.getInventory();
		for (int i = 0, size = inventory.getContainerSize(); left > 0 && i < size; i++) {
			left = remainingStack(inventory.getItem(i), item, left, settings);
		}
		if (left > 0) left = personalRoom(player.inventoryMenu, player, item, left, settings);
		if (left > 0 && menu != player.inventoryMenu && isPersonal(menu)) {
			left = personalRoom(menu, player, item, left, settings);
		}
		return left;
	}

	private static int personalRoom(AbstractContainerMenu menu, Player player, Item item, int left, ItemManagerSettings settings) {
		Inventory inventory = player.getInventory();
		for (int i = 0, size = menu.slots.size(); i < size; i++) {
			Slot slot = menu.slots.get(i);
			if (slot.container != inventory && kind(menu, slot, player) == SlotKind.HELD) {
				left = remainingStack(slot.getItem(), item, left, settings);
				if (left == 0) break;
			}
		}
		return left;
	}

	private static int remainingStack(ItemStack stack, Item item, int left, ItemManagerSettings settings) {
		int count = stack.getCount();
		if (count <= 0) return left;
		if (stack.getItem() == item) {
			left -= count;
			if (left <= 0) return 0;
		}
		ContainerPrototypes proto = prototypes();
		BundleContents bundle = settings.countBundles() && (proto.anyNonEmptyBundle || stack.hasNonDefault(DataComponents.BUNDLE_CONTENTS))
				? stack.get(DataComponents.BUNDLE_CONTENTS) : null;
		ItemContainerContents box = settings.countShulkers() && (proto.anyNonEmptyBox || stack.hasNonDefault(DataComponents.CONTAINER))
				? stack.get(DataComponents.CONTAINER) : null;
		if (bundle == null && box == null) return left;
		int room = left;
		if (bundle != null && !bundle.isEmpty()) {
			for (ItemStackTemplate inner : bundle.items()) {
				room = remaining(inner, item, room, settings);
				if (room == 0) return 0;
			}
		}
		if (box != null && !box.equals(ItemContainerContents.EMPTY)) {
			for (ItemStackTemplate inner : box.nonEmptyItems()) {
				room = remaining(inner, item, room, settings);
				if (room == 0) return 0;
			}
		}
		return (int) Math.max(0L, left - (long) count * (left - room));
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
		if (bundle != null && !bundle.isEmpty()) {
			for (ItemStackTemplate inner : bundle.items()) {
				room = remaining(inner, item, room, settings);
				if (room == 0) return 0;
			}
		}
		if (box != null && !box.equals(ItemContainerContents.EMPTY)) {
			for (ItemStackTemplate inner : box.nonEmptyItems()) {
				room = remaining(inner, item, room, settings);
				if (room == 0) return 0;
			}
		}
		return (int) Math.max(0L, left - (long) count * (left - room));
	}

	/** The largest number of units, up to {@code offered}, whose contents keep every capped item within its cap. */
	static int allowedUnits(int offered, long[] perUnit, long[] held, CapTable caps) {
		long units = offered;
		for (int i = 0; i < perUnit.length; i++) {
			if (perUnit[i] == 0L) continue;
			long room = Math.max(0L, caps.limitAt(i) - held[i]);
			units = Math.min(units, room / perUnit[i]);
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
