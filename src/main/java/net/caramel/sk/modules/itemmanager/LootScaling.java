package net.caramel.sk.modules.itemmanager;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.Bees;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;

/**
 * Scales newly generated loot by each item's rate, once, after the loot table and its modifiers ran.
 * Callers pass only loot a table just generated for players, never possessions or command output.
 */
public final class LootScaling {
	/** One generated stack never grows past this many items: a full stack of 64 at the maximum rate. */
	static final long MAX_ITEMS_PER_STACK = 64L * (long) RuleValues.MAX_RATE;

	/** Above zero while {@code /loot} generates block drops on the server thread. */
	private static int lootCommandDepth;

	private LootScaling() {
	}

	public static boolean inLootCommand() {
		return lootCommandDepth > 0;
	}

	/** Runs {@code generate} with block drop scaling off, for administrative grants. */
	public static <T> T unscaled(java.util.function.Supplier<T> generate) {
		lootCommandDepth++;
		try {
			return generate.get();
		} finally {
			lootCommandDepth--;
		}
	}

	/**
	 * Returns {@code floor(count × rate)}, plus one with probability equal to the fractional part.
	 * Draws a random number only when the product is not whole.
	 */
	static long scaledCount(int count, double rate, DoubleSupplier random) {
		double exact = count * rate;
		long whole = (long) Math.floor(exact);
		double fraction = exact - whole;
		if (fraction > 0 && random.getAsDouble() < fraction) whole++;
		return Math.min(whole, Math.max(MAX_ITEMS_PER_STACK, count));
	}

	/** The rate for this stack, or 1 when no rule applies or the stack carries stored items. */
	static double rateFor(ItemManagerSettings settings, ItemStack stack) {
		if (stack.isEmpty()) return 1.0;
		double rate = settings.rule(BuiltInRegistries.ITEM.getKey(stack.getItem())).rate();
		return rate != 1.0 && carriesContents(stack) ? 1.0 : rate;
	}

	/** Filled shulker boxes, bundles, beehives and other drops that hold a possession rather than new loot. */
	static boolean carriesContents(ItemStack stack) {
		return !stack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).equals(ItemContainerContents.EMPTY)
				|| !stack.getOrDefault(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY).isEmpty()
				|| !stack.getOrDefault(DataComponents.BEES, Bees.EMPTY).bees().isEmpty()
				|| stack.has(DataComponents.BLOCK_ENTITY_DATA)
				|| stack.has(DataComponents.CONTAINER_LOOT);
	}

	/** Emits {@code total} items like {@code template}, split at its legal stack size, keeping its components. */
	static void emit(ItemStack template, long total, Consumer<ItemStack> output) {
		int max = template.getMaxStackSize();
		while (total > 0) {
			int count = (int) Math.min(max, total);
			output.accept(template.copyWithCount(count));
			total -= count;
		}
	}

	/** Applies chances, then rates, to one finished roll of {@code table}. Returns the same list when nothing changes. */
	public static ObjectArrayList<ItemStack> generate(LootTable table, LootParams params, ObjectArrayList<ItemStack> rolled) {
		RandomSource random = params.getLevel().getRandom();
		return asArrayList(scale(LootChances.apply(table, params, rolled, random), random));
	}

	public static ObjectArrayList<ItemStack> asArrayList(List<ItemStack> stacks) {
		return stacks instanceof ObjectArrayList<ItemStack> list ? list : new ObjectArrayList<>(stacks);
	}

	/** Scales a finished list of drops. Returns the same list when nothing changes. */
	public static List<ItemStack> scale(List<ItemStack> drops, RandomSource random) {
		ItemManagerSettings settings = ItemManagerModule.lootSettings();
		if (settings == null || drops.isEmpty()) return drops;
		List<ItemStack> scaled = null;
		for (int i = 0; i < drops.size(); i++) {
			ItemStack stack = drops.get(i);
			double rate = rateFor(settings, stack);
			if (rate == 1.0) {
				if (scaled != null) scaled.add(stack);
				continue;
			}
			if (scaled == null) scaled = new ArrayList<>(drops.subList(0, i));
			emit(stack, scaledCount(stack.getCount(), rate, random::nextDouble), scaled::add);
		}
		return scaled == null ? drops : scaled;
	}

	/** Wraps a drop consumer so that each generated stack is scaled before it reaches the world. */
	public static Consumer<ItemStack> scale(Consumer<ItemStack> output, RandomSource random) {
		ItemManagerSettings settings = ItemManagerModule.lootSettings();
		if (settings == null) return output;
		return stack -> {
			double rate = rateFor(settings, stack);
			if (rate == 1.0) output.accept(stack);
			else emit(stack, scaledCount(stack.getCount(), rate, random::nextDouble), output);
		};
	}

	/**
	 * Container loot in two parts: the ordinary amount, at most what the table rolled, which vanilla places
	 * as usual, and the bonus above it, which only fills capacity left afterwards.
	 */
	public record ContainerLoot(List<ItemStack> ordinary, List<ItemStack> bonus) {
	}

	public static ContainerLoot splitForContainer(List<ItemStack> rolled, RandomSource random) {
		ItemManagerSettings settings = ItemManagerModule.lootSettings();
		if (settings == null) return new ContainerLoot(rolled, List.of());
		List<ItemStack> ordinary = new ArrayList<>(rolled.size());
		List<ItemStack> bonus = new ArrayList<>();
		for (ItemStack stack : rolled) {
			double rate = rateFor(settings, stack);
			if (rate == 1.0) {
				ordinary.add(stack);
				continue;
			}
			long total = scaledCount(stack.getCount(), rate, random::nextDouble);
			long base = Math.min(total, stack.getCount());
			emit(stack, base, ordinary::add);
			emit(stack, total - base, bonus::add);
		}
		return new ContainerLoot(ordinary, bonus);
	}

	/**
	 * Adds bonus loot to stacks of the same item that have room, then to empty slots. Stored items are never
	 * replaced, and bonus items that do not fit are not generated.
	 */
	public static void placeBonus(Container container, List<ItemStack> bonus) {
		for (ItemStack extra : bonus) {
			for (int slot = 0; slot < container.getContainerSize() && !extra.isEmpty(); slot++) {
				ItemStack existing = container.getItem(slot);
				if (!existing.isEmpty() && ItemStack.isSameItemSameComponents(existing, extra)) {
					int room = Math.min(container.getMaxStackSize(existing), existing.getMaxStackSize()) - existing.getCount();
					int moved = Math.min(room, extra.getCount());
					if (moved > 0) {
						existing.grow(moved);
						extra.shrink(moved);
					}
				}
			}
			for (int slot = 0; slot < container.getContainerSize() && !extra.isEmpty(); slot++) {
				if (container.getItem(slot).isEmpty()) {
					container.setItem(slot, extra.split(Math.min(container.getMaxStackSize(extra), extra.getCount())));
				}
			}
		}
	}
}
