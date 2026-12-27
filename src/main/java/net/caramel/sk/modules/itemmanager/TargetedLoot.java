package net.caramel.sk.modules.itemmanager;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.storage.loot.LootTable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;

/** Select one eligible weighted entry directly so even very rare rewards can reach 100%. */
final class TargetedLoot {
	private static final Map<LootTable, Map<Identifier, Optional<LootTable>>> CACHE = new WeakHashMap<>();

	private TargetedLoot() {
	}

	static synchronized LootTable select(LootTable table, HolderLookup.Provider registries, Identifier item) {
		return CACHE.computeIfAbsent(table, ignored -> new HashMap<>()).computeIfAbsent(item, ignored -> {
			var ops = registries.createSerializationContext(JsonOps.INSTANCE);
			JsonObject selected = selectPath(table, registries, item, new HashSet<>());
			if (selected == null) return Optional.empty();
			return LootTable.DIRECT_CODEC.parse(ops, selected).result();
		}).orElse(table);
	}

	private static JsonObject selectPath(LootTable table, HolderLookup.Provider registries, Identifier item, Set<LootTable> visited) {
		if (!visited.add(table)) return null;
		var ops = registries.createSerializationContext(JsonOps.INSTANCE);
		JsonElement encoded = LootTable.DIRECT_CODEC.encodeStart(ops, table).result().orElse(null);
		if (encoded == null || !encoded.getAsJsonObject().has("pools")) return null;
		JsonObject root = encoded.getAsJsonObject();
		JsonArray pools = root.getAsJsonArray("pools");
		for (JsonElement element : pools) {
			JsonObject pool = element.getAsJsonObject();
			LootEntry.Rolls rolls = LootEntry.Rolls.read(pool.get("rolls"));
			if (!canSelect(pool) || rolls == null || rolls.max() <= 0) continue;
			for (JsonElement value : pool.getAsJsonArray("entries")) {
				JsonObject entry = value.getAsJsonObject();
				if (!canSelect(entry) || entry.has("weight") && entry.get("weight").getAsInt() <= 0) continue;
				String type = entry.get("type").getAsString();
				if (type.equals("minecraft:loot_table") && entry.get("value").isJsonPrimitive()) {
					Identifier key = Identifier.tryParse(entry.get("value").getAsString());
					if (key == null) continue;
					var nested = registries.lookupOrThrow(Registries.LOOT_TABLE).get(ResourceKey.create(Registries.LOOT_TABLE, key));
					if (nested.isEmpty()) continue;
					JsonObject child = selectPath(nested.get().value(), registries, item, visited);
					if (child == null) continue;
					entry = entry.deepCopy();
					entry.add("value", child);
				} else if (!type.equals("minecraft:item") || !item.equals(LootEntry.output(entry))) {
					continue;
				}
				selectOne(pools, pool, entry, rolls);
				return root;
			}
		}
		return null;
	}

	/** Contextual conditions must still be evaluated by the original table. */
	private static boolean canSelect(JsonObject object) {
		if (LootEntry.hasModifier(object.get("modifier"), "minecraft:furnace_smelt")
				|| LootEntry.hasModifier(object.get("modifier"), "minecraft:exploration_map")) return false;
		if (!object.has("condition")) return true;
		if (!object.get("condition").isJsonObject()) return false;
		JsonObject condition = object.getAsJsonObject("condition");
		return "minecraft:random_chance".equals(condition.get("type").getAsString())
				&& condition.get("chance").isJsonPrimitive() && condition.get("chance").getAsDouble() > 0;
	}

	/** Reserve one roll for the target. Leave any remaining rolls and other pools available. */
	private static void selectOne(JsonArray pools, JsonObject pool, JsonObject entry, LootEntry.Rolls rolls) {
		pool.remove("condition");
		if (rolls.max() > 1) {
			JsonObject remaining = pool.deepCopy();
			if (rolls.min() != rolls.max()) {
				JsonObject range = remaining.getAsJsonObject("rolls");
				range.addProperty("min", Math.max(0, rolls.min() - 1));
				range.addProperty("max", rolls.max() - 1);
			} else {
				remaining.addProperty("rolls", rolls.max() - 1);
			}
			pools.add(remaining);
		}
		JsonArray entries = new JsonArray();
		JsonObject selected = entry.deepCopy();
		selected.remove("condition");
		entries.add(selected);
		pool.add("entries", entries);
		pool.addProperty("rolls", 1);
		pool.remove("bonus_rolls");
	}
}
