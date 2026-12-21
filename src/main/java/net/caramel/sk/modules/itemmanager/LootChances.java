package net.caramel.sk.modules.itemmanager;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/**
 * Applies each item's chance: how many tries a loot table gets at yielding it. Extra tries roll the same
 * table with the same conditions, and the first roll with the item replaces the original. When that would lose
 * another boosted item, the new item is added instead, so boosted items never lower each other's odds. An item
 * never appears where the table could not yield it. A chance below 1 removes the item from that share of rolls.
 */
public final class LootChances {
	/** The items each table can yield. An empty Optional means any item. Tables are replaced on a data reload. */
	private static final Map<LootTable, Optional<Set<Identifier>>> YIELDS = Collections.synchronizedMap(new WeakHashMap<>());

	private static final ThreadLocal<Boolean> RETRYING = ThreadLocal.withInitial(() -> false);

	private LootChances() {
	}

	/** True during an extra try, when costly structure searches must not run. */
	public static boolean retrying() {
		return RETRYING.get();
	}

	/** Applies the chances to one finished roll of {@code table}. Returns the same list when nothing changes. */
	public static List<ItemStack> apply(LootTable table, LootParams params, List<ItemStack> rolled, RandomSource random) {
		Map<Identifier, Double> chances = ItemManagerModule.lootChances();
		if (chances.isEmpty()) return rolled;
		Map<Identifier, Double> boosted = new HashMap<>();
		chances.forEach((id, chance) -> {
			if (chance > 1 && mayYield(table, params, id)) boosted.put(id, chance);
		});
		List<ItemStack> result = boosted.isEmpty() ? rolled : retry(rolled, boosted, random::nextDouble, () -> {
			RETRYING.set(true);
			try {
				return table.getRandomItems(params, random);
			} finally {
				RETRYING.set(false);
			}
		});
		return reduce(result, chances, random::nextDouble);
	}

	/**
	 * Rolls again until every boosted item appeared or ran out of tries. A roll with a new boosted item replaces
	 * the result if it also has those already found, and otherwise adds only the new item to it.
	 */
	static List<ItemStack> retry(List<ItemStack> rolled, Map<Identifier, Double> boosted, DoubleSupplier random, Supplier<List<ItemStack>> roll) {
		List<ItemStack> result = rolled;
		Set<Identifier> found = present(result, boosted.keySet());
		Map<Identifier, Long> tries = new HashMap<>();
		boosted.forEach((id, chance) -> {
			if (!found.contains(id)) tries.put(id, LootScaling.scaledCount(1, chance, random));
		});
		for (int attempt = 2; ; attempt++) {
			int current = attempt;
			tries.values().removeIf(allowed -> allowed < current);
			if (tries.isEmpty()) return result;
			List<ItemStack> candidate = roll.get();
			Set<Identifier> seen = present(candidate, boosted.keySet());
			if (Collections.disjoint(seen, tries.keySet())) continue;
			if (seen.containsAll(found)) {
				result = candidate;
			} else {
				seen.retainAll(tries.keySet());
				result = new ArrayList<>(result);
				for (ItemStack stack : candidate) {
					if (!stack.isEmpty() && seen.contains(id(stack))) result.add(stack);
				}
			}
			found.addAll(seen);
			tries.keySet().removeAll(seen);
		}
	}

	/** Removes each item whose chance is below 1 from the matching share of rolls. */
	static List<ItemStack> reduce(List<ItemStack> rolled, Map<Identifier, Double> chances, DoubleSupplier random) {
		Set<Identifier> removed = new HashSet<>();
		for (Identifier id : present(rolled, chances.keySet())) {
			double chance = chances.get(id);
			if (chance < 1 && random.getAsDouble() >= chance) removed.add(id);
		}
		if (removed.isEmpty()) return rolled;
		List<ItemStack> kept = new ArrayList<>(rolled);
		kept.removeIf(stack -> removed.contains(id(stack)) && !LootScaling.carriesContents(stack));
		return kept;
	}

	private static Set<Identifier> present(List<ItemStack> stacks, Set<Identifier> wanted) {
		Set<Identifier> present = new HashSet<>();
		for (ItemStack stack : stacks) {
			if (!stack.isEmpty() && wanted.contains(id(stack))) present.add(id(stack));
		}
		return present;
	}

	private static Identifier id(ItemStack stack) {
		return BuiltInRegistries.ITEM.getKey(stack.getItem());
	}

	/** Keeps tables that can never yield the item, such as stone's for flint, from rolling again for nothing. */
	private static boolean mayYield(LootTable table, LootParams params, Identifier item) {
		Optional<Set<Identifier>> yields = YIELDS.get(table);
		if (yields == null) {
			yields = yields(table, params.getLevel().getServer().reloadableRegistries().lookup());
			YIELDS.put(table, yields);
		}
		return yields.isEmpty() || yields.get().contains(item);
	}

	/** Collects every item, item tag and nested table the table names. May include items it cannot yield, never the reverse. */
	private static Optional<Set<Identifier>> yields(LootTable table, HolderLookup.Provider registries) {
		Set<Identifier> items = new HashSet<>();
		boolean known = collect(table, registries, items, new HashSet<>());
		return known ? Optional.of(items) : Optional.empty();
	}

	private static boolean collect(LootTable table, HolderLookup.Provider registries, Set<Identifier> items, Set<LootTable> visited) {
		if (!visited.add(table)) return true;
		Optional<JsonElement> json = LootTable.DIRECT_CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), table).result();
		return json.isPresent() && collect(json.get(), registries, items, visited);
	}

	/** Returns false when the element can turn an item into one it does not name. */
	private static boolean collect(JsonElement element, HolderLookup.Provider registries, Set<Identifier> items, Set<LootTable> visited) {
		if (element instanceof JsonObject object) {
			for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
				if (!collect(entry.getValue(), registries, items, visited)) return false;
			}
			return true;
		}
		if (element instanceof JsonArray array) {
			for (JsonElement child : array) {
				if (!collect(child, registries, items, visited)) return false;
			}
			return true;
		}
		if (!(element instanceof JsonPrimitive primitive) || !primitive.isString()) return true;
		String text = primitive.getAsString();
		Identifier id = Identifier.tryParse(text.startsWith("#") ? text.substring(1) : text);
		if (id == null) return true;
		if (id.equals(Identifier.withDefaultNamespace("furnace_smelt"))) return false;
		if (registries.lookup(Registries.ITEM_MODIFIER).flatMap(lookup -> lookup.get(ResourceKey.create(Registries.ITEM_MODIFIER, id))).isPresent()) return false;
		if (BuiltInRegistries.ITEM.containsKey(id)) items.add(id);
		BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, id))
				.forEach(holder -> items.add(BuiltInRegistries.ITEM.getKey(holder.value())));
		var nested = registries.lookup(Registries.LOOT_TABLE).flatMap(lookup -> lookup.get(ResourceKey.create(Registries.LOOT_TABLE, id)));
		return nested.isEmpty() || collect(nested.get().value(), registries, items, visited);
	}
}
