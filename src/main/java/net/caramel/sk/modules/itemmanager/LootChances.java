package net.caramel.sk.modules.itemmanager;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.Predicate;

/** Decide each percentage once per source, then obtain matching stacks from the source's loot table. */
public final class LootChances {
	/** Mixed into {@link LootTable} to cache per-table yields and relevant chance rules without locks or WeakHashMaps. */
	public interface TableCache {
		Optional<Set<Identifier>> sk$getYields();
		void sk$setYields(Optional<Set<Identifier>> yields);
		int sk$getChanceVersion();
		Object sk$getRelevantChances();
		void sk$setRelevantChances(int version, Object relevant);
	}

	record ChanceRuleEntry(Identifier id, Item item, ItemRule rule) {
	}

	static final class CompiledChances {
		static final ChanceRuleEntry[] NONE = new ChanceRuleEntry[0];

		final int version;
		final Map<Identifier, ItemRule> byId;
		final Reference2ObjectOpenHashMap<Item, ItemRule> byItem;
		final ChanceRuleEntry[] entries;

		private CompiledChances(int version, Map<Identifier, ItemRule> byId,
				Reference2ObjectOpenHashMap<Item, ItemRule> byItem, ChanceRuleEntry[] entries) {
			this.version = version;
			this.byId = byId;
			this.byItem = byItem;
			this.entries = entries;
		}

		static CompiledChances build(int version, Map<Identifier, ItemRule> rules) {
			Reference2ObjectOpenHashMap<Item, ItemRule> byItem = new Reference2ObjectOpenHashMap<>();
			ChanceRuleEntry[] entries = new ChanceRuleEntry[rules.size()];
			int i = 0;
			for (Map.Entry<Identifier, ItemRule> entry : rules.entrySet()) {
				Identifier id = entry.getKey();
				ItemRule rule = entry.getValue();
				Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
				if (item != null) byItem.put(item, rule);
				entries[i++] = new ChanceRuleEntry(id, item, rule);
			}
			return new CompiledChances(version, rules, byItem, entries);
		}
	}

	/** Fallback cache when mixins are not applied (such as unit tests). */
	private static final Map<LootTable, Optional<Set<Identifier>>> YIELDS = Collections.synchronizedMap(new WeakHashMap<>());

	private static final Identifier SMELT = Identifier.withDefaultNamespace("furnace_smelt");

	private static final AtomicInteger RETRYING_DEPTH = new AtomicInteger();
	private static final ThreadLocal<Boolean> RETRYING = ThreadLocal.withInitial(() -> false);

	private LootChances() {
	}

	/** True during an extra try, when costly structure searches must not run. */
	public static boolean retrying() {
		return RETRYING_DEPTH.get() > 0 && RETRYING.get();
	}

	/** Applies the chances to one finished roll of {@code table}. Returns the same list when nothing changes. */
	public static List<ItemStack> apply(LootTable table, LootParams params, List<ItemStack> rolled, RandomSource random) {
		CompiledChances compiled = ItemManagerModule.compiledLootChances();
		if (compiled == null) return rolled;
		ChanceRuleEntry[] relevant = relevantFor(table, params, compiled);
		return applyCompiled(rolled, compiled, relevant, random::nextDouble, target -> {
			RETRYING_DEPTH.incrementAndGet();
			RETRYING.set(true);
			try {
				LootTable source = compiled.byId.get(target).chancePercent().isPresent()
						? TargetedLoot.select(table, params.getLevel().getServer().reloadableRegistries().lookup(), target) : table;
				return source.getRandomItems(params, random);
			} finally {
				RETRYING.remove();
				RETRYING_DEPTH.decrementAndGet();
			}
		});
	}

	static List<ItemStack> applyRules(List<ItemStack> rolled, Map<Identifier, ItemRule> rules,
			Predicate<Identifier> eligible, DoubleSupplier random, Function<Identifier, List<ItemStack>> roll) {
		CompiledChances compiled = CompiledChances.build(0, rules);
		List<ChanceRuleEntry> matched = null;
		for (ChanceRuleEntry entry : compiled.entries) {
			if (eligible.test(entry.id)) {
				if (matched == null) matched = new ArrayList<>(4);
				matched.add(entry);
			}
		}
		ChanceRuleEntry[] relevant = matched == null ? CompiledChances.NONE : matched.toArray(CompiledChances.NONE);
		return applyCompiled(rolled, compiled, relevant, random, roll);
	}

	private static List<ItemStack> applyCompiled(List<ItemStack> rolled, CompiledChances compiled,
			ChanceRuleEntry[] relevant, DoubleSupplier random, Function<Identifier, List<ItemStack>> roll) {
		if (relevant.length == 0 && !containsAnyRuled(rolled, compiled.byItem)) return rolled;

		Map<Identifier, Double> boosted = null;
		Map<Identifier, Double> reductions = null;
		for (ChanceRuleEntry entry : relevant) {
			ItemRule rule = entry.rule;
			if (rule.chancePercent().isPresent()) {
				double percent = rule.chancePercent().getAsDouble();
				if (percent == 0.0 || random.getAsDouble() >= percent / 100.0) {
					if (containsItem(rolled, entry.item, entry.id)) {
						if (reductions == null) reductions = new HashMap<>(4);
						reductions.put(entry.id, 0.0);
					}
				} else {
					// Limit work when the current tool, biome or other conditions prevent a match.
					if (boosted == null) boosted = new HashMap<>(4);
					boosted.put(entry.id, 100.0);
				}
			} else if (rule.legacyChance() < 1.0) {
				if (containsItem(rolled, entry.item, entry.id)) {
					if (reductions == null) reductions = new HashMap<>(4);
					reductions.put(entry.id, rule.legacyChance());
				}
			} else {
				if (boosted == null) boosted = new HashMap<>(4);
				boosted.put(entry.id, rule.legacyChance());
			}
		}
		// Handle any rolled item whose rule was not predicted by static table yields (e.g. dynamic modifiers).
		for (int i = 0, size = rolled.size(); i < size; i++) {
			ItemStack stack = rolled.get(i);
			if (stack.isEmpty()) continue;
			Item item = stack.getItem();
			ItemRule rule = compiled.byItem.get(item);
			if (rule == null) continue;
			Identifier id = id(stack);
			if (alreadyListed(relevant, id)
					|| (boosted != null && boosted.containsKey(id))
					|| (reductions != null && reductions.containsKey(id))) continue;
			if (rule.chancePercent().isPresent()) {
				double percent = rule.chancePercent().getAsDouble();
				if (percent == 0.0 || random.getAsDouble() >= percent / 100.0) {
					if (reductions == null) reductions = new HashMap<>(4);
					reductions.put(id, 0.0);
				} else {
					if (boosted == null) boosted = new HashMap<>(4);
					boosted.put(id, 100.0);
				}
			} else if (rule.legacyChance() < 1.0) {
				if (reductions == null) reductions = new HashMap<>(4);
				reductions.put(id, rule.legacyChance());
			}
		}
		if (boosted == null && reductions == null) return rolled;
		List<ItemStack> result = boosted == null ? rolled : retry(rolled, boosted, random, roll);
		// A retry may have introduced a blocked/reduced item (even from another mod's drop modifier) or a missed percentage item.
		if (boosted != null) {
			for (ChanceRuleEntry entry : compiled.entries) {
				if (reductions != null && reductions.containsKey(entry.id)) continue;
				ItemRule rule = entry.rule;
				if (rule.chancePercent().isPresent() && rule.chancePercent().getAsDouble() == 0.0) {
					if (reductions == null) reductions = new HashMap<>(4);
					reductions.put(entry.id, 0.0);
				} else if (rule.legacyChance() < 1.0) {
					if (reductions == null) reductions = new HashMap<>(4);
					reductions.put(entry.id, rule.legacyChance());
				}
			}
			for (ChanceRuleEntry entry : relevant) {
				if ((reductions != null && reductions.containsKey(entry.id)) || boosted.containsKey(entry.id)) continue;
				if (entry.rule.chancePercent().isPresent()) {
					if (reductions == null) reductions = new HashMap<>(4);
					reductions.put(entry.id, 0.0);
				}
			}
		}
		return reductions == null ? result : reduce(result, reductions, random);
	}

	private static boolean alreadyListed(ChanceRuleEntry[] relevant, Identifier id) {
		for (ChanceRuleEntry entry : relevant) {
			if (entry.id.equals(id)) return true;
		}
		return false;
	}

	private static boolean containsAnyRuled(List<ItemStack> rolled, Reference2ObjectOpenHashMap<Item, ItemRule> byItem) {
		for (int i = 0, size = rolled.size(); i < size; i++) {
			ItemStack stack = rolled.get(i);
			if (!stack.isEmpty() && byItem.containsKey(stack.getItem())) return true;
		}
		return false;
	}

	private static boolean containsItem(List<ItemStack> rolled, Item item, Identifier id) {
		for (int i = 0, size = rolled.size(); i < size; i++) {
			ItemStack stack = rolled.get(i);
			if (stack.isEmpty()) continue;
			if (item != null ? stack.is(item) : id.equals(id(stack))) return true;
		}
		return false;
	}

	private static ChanceRuleEntry[] relevantFor(LootTable table, LootParams params, CompiledChances compiled) {
		if (table instanceof TableCache cache) {
			if (cache.sk$getChanceVersion() == compiled.version) {
				return (ChanceRuleEntry[]) cache.sk$getRelevantChances();
			}
			Optional<Set<Identifier>> yields = cache.sk$getYields();
			if (yields == null) {
				yields = yields(table, params.getLevel());
				cache.sk$setYields(yields);
			}
			ChanceRuleEntry[] relevant = filterRelevant(yields, compiled.entries);
			cache.sk$setRelevantChances(compiled.version, relevant);
			return relevant;
		}
		Optional<Set<Identifier>> yields = YIELDS.get(table);
		if (yields == null) {
			yields = yields(table, params.getLevel());
			YIELDS.put(table, yields);
		}
		return filterRelevant(yields, compiled.entries);
	}

	private static ChanceRuleEntry[] filterRelevant(Optional<Set<Identifier>> yields, ChanceRuleEntry[] entries) {
		if (yields.isEmpty()) return entries;
		Set<Identifier> set = yields.get();
		List<ChanceRuleEntry> matched = null;
		for (ChanceRuleEntry entry : entries) {
			if (set.contains(entry.id)) {
				if (matched == null) matched = new ArrayList<>(4);
				matched.add(entry);
			}
		}
		return matched == null ? CompiledChances.NONE : matched.toArray(CompiledChances.NONE);
	}

	/**
	 * Rolls again until every boosted item appeared or ran out of tries. A roll with a new boosted item replaces
	 * the result if it also has those already found, and otherwise adds only the new item to it.
	 */
	static List<ItemStack> retry(List<ItemStack> rolled, Map<Identifier, Double> boosted, DoubleSupplier random, Function<Identifier, List<ItemStack>> roll) {
		List<ItemStack> result = rolled;
		Set<Identifier> found = presentMutable(result, boosted.keySet());
		Map<Identifier, Long> tries = new LinkedHashMap<>();
		for (Map.Entry<Identifier, Double> entry : boosted.entrySet()) {
			Identifier id = entry.getKey();
			if (found.contains(id)) continue;
			long remaining = LootScaling.scaledCount(1, entry.getValue(), random) - 1;
			if (remaining > 0) tries.put(id, remaining);
		}
		while (!tries.isEmpty()) {
			// A targeted roll can exclude other entries. Charge only the requested item.
			Identifier target = tries.keySet().iterator().next();
			List<ItemStack> candidate = roll.apply(target);
			Set<Identifier> seen = presentMutable(candidate, boosted.keySet());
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
		Set<Identifier> present = present(rolled, chances.keySet());
		if (present.isEmpty()) return rolled;
		Set<Identifier> removed = null;
		for (Identifier id : present) {
			double chance = chances.get(id);
			if (chance < 1 && random.getAsDouble() >= chance) {
				if (removed == null) removed = new HashSet<>(4);
				removed.add(id);
			}
		}
		if (removed == null) return rolled;
		List<ItemStack> kept = new ArrayList<>(rolled.size());
		for (int i = 0, size = rolled.size(); i < size; i++) {
			ItemStack stack = rolled.get(i);
			if (!removed.contains(id(stack)) || LootScaling.carriesContents(stack)) kept.add(stack);
		}
		return kept;
	}

	private static Set<Identifier> presentMutable(List<ItemStack> stacks, Set<Identifier> wanted) {
		Set<Identifier> present = new HashSet<>(4);
		for (int i = 0, size = stacks.size(); i < size; i++) {
			ItemStack stack = stacks.get(i);
			if (!stack.isEmpty()) {
				Identifier id = id(stack);
				if (wanted.contains(id)) present.add(id);
			}
		}
		return present;
	}

	private static Set<Identifier> present(List<ItemStack> stacks, Set<Identifier> wanted) {
		Set<Identifier> present = null;
		for (int i = 0, size = stacks.size(); i < size; i++) {
			ItemStack stack = stacks.get(i);
			if (!stack.isEmpty()) {
				Identifier id = id(stack);
				if (wanted.contains(id)) {
					if (present == null) present = new HashSet<>(4);
					present.add(id);
				}
			}
		}
		return present == null ? Collections.emptySet() : present;
	}

	private static Identifier id(ItemStack stack) {
		return BuiltInRegistries.ITEM.getKey(stack.getItem());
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
