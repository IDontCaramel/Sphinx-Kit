package net.caramel.sk.modules.itemmanager;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.storage.loot.LootTable;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.WeakHashMap;

/** Original, zero-luck odds for weighted pools. Context-dependent odds are reported as variable. */
final class LootOdds {
	private static final Map<HolderLookup.Provider, Map<Identifier, JsonObject>> CACHE = new WeakHashMap<>();

	private LootOdds() {
	}

	private static Map<Identifier, JsonObject> encode(HolderLookup.Provider registries) {
		Map<Identifier, JsonObject> tables = new HashMap<>();
		var ops = registries.createSerializationContext(JsonOps.INSTANCE);
		registries.lookupOrThrow(Registries.LOOT_TABLE).listElements().forEach(holder ->
				LootTable.DIRECT_CODEC.encodeStart(ops, holder.value()).result().ifPresent(json ->
						tables.put(holder.key().identifier(), json.getAsJsonObject())));
		return tables;
	}

	static String describe(HolderLookup.Provider registries, Identifier item) {
		Map<Identifier, JsonObject> tables;
		synchronized (CACHE) {
			tables = CACHE.computeIfAbsent(registries, LootOdds::encode);
		}
		Map<Identifier, String> lines = new TreeMap<>();
		DecimalFormat format = new DecimalFormat("0.####%", DecimalFormatSymbols.getInstance(Locale.ROOT));
		for (Identifier key : tables.keySet()) {
			if (key.getPath().startsWith("equipment/")) continue;
			double chance = probability(tables, key, item, new HashSet<>());
			if (chance == 0) continue;
			lines.put(key, Double.isNaN(chance) ? "variable" : format.format(chance));
		}
		if (lines.isEmpty()) return "No original chance found in named loot entries.";
		StringBuilder result = new StringBuilder("Original chance by loot table (zero luck)");
		lines.forEach((key, value) -> result.append("\n").append(key).append(" — ").append(value));
		return result.toString();
	}

	static double probability(Map<Identifier, JsonObject> tables, Identifier key, Identifier item, Set<Identifier> visiting) {
		JsonObject table = tables.get(key);
		if (table == null || !table.has("pools") || !visiting.add(key)) return 0;
		double miss = 1;
		for (JsonElement element : table.getAsJsonArray("pools")) {
			JsonObject pool = element.getAsJsonObject();
			double weight = 0;
			double hits = 0;
			boolean conditional = false;
			for (JsonElement entryElement : pool.getAsJsonArray("entries")) {
				JsonObject entry = entryElement.getAsJsonObject();
				double share = entry.has("weight") ? entry.get("weight").getAsDouble() : 1;
				if (share <= 0) continue;
				weight += share;
				conditional |= entry.has("condition") || entry.has("children");
				double chance = 0;
				switch (entry.get("type").getAsString()) {
					case "minecraft:item" -> {
						if (item.equals(LootEntry.output(entry))) chance = 1;
					}
					case "minecraft:tag" -> {
						conditional = true;
						if (includes(entry.get("items"), item)) chance = Double.NaN;
					}
					case "minecraft:loot_table" -> {
						JsonElement value = entry.get("value");
						if (value.isJsonPrimitive()) chance = probability(tables, Identifier.tryParse(value.getAsString()), item, visiting);
						else if (mentions(value, item)) chance = Double.NaN;
					}
					default -> {
						if (mentions(entry, item)) chance = Double.NaN;
					}
				}
				if (chance != 0 && !preservesItem(entry)) chance = Double.NaN;
				hits += share * chance;
			}
			if (hits == 0 || weight == 0) continue;
			if (conditional || !preservesItem(pool) || !preservesItem(table)) {
				miss = Double.NaN;
				continue;
			}
			double enabled = 1;
			if (pool.has("condition")) {
				JsonElement condition = pool.get("condition");
				if (!condition.isJsonObject() || !condition.getAsJsonObject().has("chance")
						|| !"minecraft:random_chance".equals(condition.getAsJsonObject().get("type").getAsString())
						|| !condition.getAsJsonObject().get("chance").isJsonPrimitive()) enabled = Double.NaN;
				else enabled = condition.getAsJsonObject().get("chance").getAsDouble();
			}
			double poolMiss = 1 - enabled * (1 - missChance(pool.get("rolls"), 1 - hits / weight));
			if (poolMiss == 0) {
				miss = 0;
				break;
			}
			miss *= poolMiss;
		}
		visiting.remove(key);
		return 1 - miss;
	}

	private static boolean mentions(JsonElement json, Identifier item) {
		return json.toString().contains("\"" + item + "\"");
	}

	private static boolean includes(JsonElement items, Identifier item) {
		if (items == null) return false;
		if (items.isJsonArray()) {
			for (JsonElement value : items.getAsJsonArray()) if (includes(value, item)) return true;
			return false;
		}
		if (!items.isJsonPrimitive()) return false;
		String name = items.getAsString();
		if (!name.startsWith("#")) return item.equals(Identifier.tryParse(name));
		Identifier tag = Identifier.tryParse(name.substring(1));
		if (tag == null) return false;
		for (var holder : BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, tag))) {
			if (item.equals(BuiltInRegistries.ITEM.getKey(holder.value()))) return true;
		}
		return false;
	}

	private static boolean preservesItem(JsonObject object) {
		JsonElement modifier = object.get("modifier");
		if (modifier == null) return true;
		if (!modifier.isJsonArray()) return preservesCount(modifier);
		for (JsonElement part : modifier.getAsJsonArray()) if (!preservesCount(part)) return false;
		return true;
	}

	private static boolean preservesCount(JsonElement modifier) {
		if (!modifier.isJsonObject()) return false;
		JsonObject function = modifier.getAsJsonObject();
		return switch (function.get("type").getAsString()) {
			case "minecraft:enchant_randomly", "minecraft:enchant_with_levels", "minecraft:set_enchantments",
					"minecraft:set_damage", "minecraft:set_potion", "minecraft:set_stew_effect",
					"minecraft:set_instrument", "minecraft:set_ominous_bottle_amplifier" -> true;
			case "minecraft:set_count" -> {
				LootEntry.Rolls count = LootEntry.Rolls.read(function.get("count"));
				yield count != null && count.min() >= 1;
			}
			default -> false;
		};
	}

	private static double missChance(JsonElement rolls, double miss) {
		LootEntry.Rolls range = LootEntry.Rolls.read(rolls);
		if (range == null || range.min() < 0) return Double.NaN;
		if (range.min() == range.max()) return Math.pow(miss, range.min());
		double count = (double) range.max() - range.min() + 1;
		return Math.pow(miss, range.min()) * (1 - Math.pow(miss, count)) / ((1 - miss) * count);
	}
}
