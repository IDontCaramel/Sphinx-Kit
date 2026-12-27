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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.Predicate;

/** Decide each percentage once per source, then obtain matching stacks from the source's loot table. */
public final class LootChances {
	/** The items each table can yield. An empty Optional means any item. Tables are replaced on a data reload. */
	private static final Map<LootTable, Optional<Set<Identifier>>> YIELDS = Collections.synchronizedMap(new WeakHashMap<>());

	private static final Identifier SMELT = Identifier.withDefaultNamespace("furnace_smelt");

	private static final ThreadLocal<Boolean> RETRYING = ThreadLocal.withInitial(() -> false);

	private LootChances() {
	}

	/** True during an extra try, when costly structure searches must not run. */
	public static boolean retrying() {
		return RETRYING.get();
	}

	/** Applies the chances to one finished roll of {@code table}. Returns the same list when nothing changes. */
	public static List<ItemStack> apply(LootTable table, LootParams params, List<ItemStack> rolled, RandomSource random) {
		Map<Identifier, ItemRule> rules = ItemManagerModule.lootChances();
		if (rules.isEmpty()) return rolled;
		return applyRules(rolled, rules, id -> mayYield(table, params, id), random::nextDouble, target -> {
			RETRYING.set(true);
			try {
				LootTable source = rules.get(target).chancePercent().isPresent()
						? TargetedLoot.select(table, params.getLevel().getServer().reloadableRegistries().lookup(), target) : table;
				return source.getRandomItems(params, random);
			} finally {
				RETRYING.remove();
			}
		});
	}

	static List<ItemStack> applyRules(List<ItemStack> rolled, Map<Identifier, ItemRule> rules,
			Predicate<Identifier> eligible, DoubleSupplier random, Function<Identifier, List<ItemStack>> roll) {
		Map<Identifier, Double> boosted = new HashMap<>();
		Map<Identifier, Double> reductions = new HashMap<>();
		rules.forEach((id, rule) -> {
			if (rule.chancePercent().isPresent()) {
				double percent = rule.chancePercent().getAsDouble();
				if (percent > 0 && !eligible.test(id) && rolled.stream().noneMatch(stack -> id.equals(id(stack)))) return;
				if (percent == 0 || random.getAsDouble() >= percent / 100) {
					reductions.put(id, 0.0);
				} else {
					// Limit work when the current tool, biome or other conditions prevent a match.
					boosted.put(id, 100.0);
				}
			} else if (rule.legacyChance() < 1) {
				reductions.put(id, rule.legacyChance());
			} else if (eligible.test(id)) {
				boosted.put(id, rule.legacyChance());
			}
		});
		List<ItemStack> result = boosted.isEmpty() ? rolled : retry(rolled, boosted, random, roll);
		return reductions.isEmpty() ? result : reduce(result, reductions, random);
	}

	/**
	 * Rolls again until every boosted item appeared or ran out of tries. A roll with a new boosted item replaces
	 * the result if it also has those already found, and otherwise adds only the new item to it.
	 */
	static List<ItemStack> retry(List<ItemStack> rolled, Map<Identifier, Double> boosted, DoubleSupplier random, Function<Identifier, List<ItemStack>> roll) {
		List<ItemStack> result = rolled;
		Set<Identifier> found = present(result, boosted.keySet());
		Map<Identifier, Long> tries = new LinkedHashMap<>();
		boosted.forEach((id, chance) -> {
			if (found.contains(id)) return;
			long remaining = LootScaling.scaledCount(1, chance, random) - 1;
			if (remaining > 0) tries.put(id, remaining);
		});
		while (!tries.isEmpty()) {
			// A targeted roll can exclude other entries. Charge only the requested item.
			Identifier target = tries.keySet().iterator().next();
			List<ItemStack> candidate = roll.apply(target);
			Set<Identifier> seen = present(candidate, boosted.keySet());
			boolean keepsPrevious = seen.containsAll(found);
			seen.retainAll(tries.keySet());
			long remaining = tries.remove(target) - 1;
			if (remaining > 0) tries.put(target, remaining);
			if (seen.isEmpty()) continue;
			if (keepsPrevious) {
				result = candidate;
			} else {
				result = new ArrayList<>(result);
				for (ItemStack stack : candidate) {
					if (!stack.isEmpty() && seen.contains(id(stack))) result.add(stack);
				}
			}
			found.addAll(seen);
			tries.keySet().removeAll(seen);
		}
		return result;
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
			yields = yields(table, params.getLevel());
			YIELDS.put(table, yields);
		}
		return yields.isEmpty() || yields.get().contains(item);
	}

	/** Collects every item, item tag and nested table the table names. May include items it cannot yield, never the reverse. */
	private static Optional<Set<Identifier>> yields(LootTable table, ServerLevel level) {
		HolderLookup.Provider registries = level.getServer().reloadableRegistries().lookup();
		Set<Identifier> items = new HashSet<>();
		boolean known = collect(table, registries, items, new HashSet<>());
		if (!known) return Optional.empty();
		if (items.remove(SMELT)) {
			for (Identifier item : Set.copyOf(items)) {
				SingleRecipeInput input = new SingleRecipeInput(new ItemStack(BuiltInRegistries.ITEM.getValue(item)));
				level.recipeAccess().getRecipeFor(RecipeType.SMELTING, input, level)
						.ifPresent(recipe -> items.add(id(recipe.value().assemble(input))));
			}
		}
		return Optional.of(items);
	}

	private static boolean collect(LootTable table, HolderLookup.Provider registries, Set<Identifier> items, Set<LootTable> visited) {
		if (!visited.add(table)) return true;
		Optional<JsonElement> json = LootTable.DIRECT_CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), table).result();
		return json.isPresent() && collect(json.get(), registries, items, visited);
	}

	/** Returns false when the element can turn an item into one it does not name. */
	private static boolean collect(JsonElement element, HolderLookup.Provider registries, Set<Identifier> items, Set<LootTable> visited) {
		if (element instanceof JsonObject object) {
			boolean itemEntry = object.has("type") && object.get("type").isJsonPrimitive()
					&& "minecraft:item".equals(object.get("type").getAsString()) && object.has("name") && object.get("name").isJsonPrimitive();
			if (itemEntry && !LootEntry.hasModifier(object.get("modifier"), "minecraft:exploration_map")) {
				Identifier output = LootEntry.output(object);
				if (output != null) items.add(output);
			}
			for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
				if (itemEntry && entry.getKey().equals("name")) continue;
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
		if (id.equals(SMELT)) items.add(SMELT);
		if (registries.lookup(Registries.ITEM_MODIFIER).flatMap(lookup -> lookup.get(ResourceKey.create(Registries.ITEM_MODIFIER, id))).isPresent()) return false;
		if (BuiltInRegistries.ITEM.containsKey(id)) items.add(id);
		BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, id))
				.forEach(holder -> items.add(BuiltInRegistries.ITEM.getKey(holder.value())));
		var nested = registries.lookup(Registries.LOOT_TABLE).flatMap(lookup -> lookup.get(ResourceKey.create(Registries.LOOT_TABLE, id)));
		return nested.isEmpty() || collect(nested.get().value(), registries, items, visited);
	}
}
