package net.caramel.sk.modules.itemmanager;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.Identifier;

/** Shared interpretation of loot entries for eligibility, targeting and original odds. */
final class LootEntry {
	private LootEntry() {
	}

	static Identifier output(JsonObject entry) {
		Identifier name = Identifier.tryParse(entry.get("name").getAsString());
		if (Identifier.withDefaultNamespace("book").equals(name) && enchantsBook(entry.get("modifier"))) {
			return Identifier.withDefaultNamespace("enchanted_book");
		}
		return name;
	}

	private static boolean enchantsBook(JsonElement modifier) {
		if (modifier == null) return false;
		if (modifier.isJsonArray()) {
			for (JsonElement part : modifier.getAsJsonArray()) if (enchantsBook(part)) return true;
			return false;
		}
		if (!modifier.isJsonObject() || modifier.getAsJsonObject().has("condition")) return false;
		return switch (modifier.getAsJsonObject().get("type").getAsString()) {
			case "minecraft:enchant_randomly", "minecraft:enchant_with_levels", "minecraft:set_enchantments" -> true;
			default -> false;
		};
	}

	static boolean hasModifier(JsonElement modifier, String type) {
		if (modifier == null) return false;
		if (modifier.isJsonArray()) {
			for (JsonElement part : modifier.getAsJsonArray()) if (hasModifier(part, type)) return true;
			return false;
		}
		return modifier.isJsonObject() && type.equals(modifier.getAsJsonObject().get("type").getAsString());
	}

	record Rolls(int min, int max) {
		static Rolls read(JsonElement value) {
			if (value == null) return null;
			if (value.isJsonPrimitive()) return new Rolls(value.getAsInt(), value.getAsInt());
			JsonObject range = value.getAsJsonObject();
			if ("minecraft:constant".equals(range.get("type").getAsString())) return read(range.get("value"));
			if (!"minecraft:uniform".equals(range.get("type").getAsString())
					|| !range.get("min").isJsonPrimitive() || !range.get("max").isJsonPrimitive()) return null;
			int min = range.get("min").getAsInt();
			int max = range.get("max").getAsInt();
			return min < 0 || max < min ? null : new Rolls(min, max);
		}
	}
}
