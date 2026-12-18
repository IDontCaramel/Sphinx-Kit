package net.caramel.sphinx.modules.density.worldgen;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OreOverlayBuilderTest {
    private static final Identifier BLOCK = Identifier.parse("test:ore");
    private static final Identifier PLACED = Identifier.parse("test:ore_placed");
    private static final Identifier RESOURCE = WorldgenResourceIds.resourceId(PLACED, "worldgen/placed_feature");
    private static final OreFamilyCatalog CATALOG = new OreFamilyCatalog(List.of(
            new OreFamily(List.of(BLOCK), List.of(), List.of(PLACED))));

    @Test
    void generatedJsonMatchesPreviousBuilderWithoutChangingSource() {
        // Include inline features and unknown fields used by datapacks and other mods.
        JsonObject source = JsonParser.parseString("""
                {
                  "feature": {"type": "test:custom", "config": {"targets": [1, 2, 3]}},
                  "placement": [
                    {"type": "minecraft:count", "count": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 4}},
                    {"type": "minecraft:biome"}
                  ],
                  "custom": {"nested": [{"value": "<ore>&'"}], "enabled": true}
                }
                """).getAsJsonObject();
        JsonObject original = source.deepCopy();
        var builder = new OreOverlayBuilder();
        for (double multiplier : new double[]{0.0, 0.1, 0.5, 1.5, 2.0, 10.0}) {
            var result = builder.build(Map.of(PLACED, source), CATALOG, Map.of(BLOCK, multiplier));
            assertEquals(0, result.skipped());
            assertEquals(Map.of(RESOURCE, previousOverlay(source, multiplier)), result.resources());
            assertEquals(original, source, "building an overlay must not mutate shared source JSON");
        }
    }

    @Test
    void defaultsProduceNoOverrides() {
        JsonObject source = JsonParser.parseString("{\"feature\":\"test:ore\",\"placement\":[]}").getAsJsonObject();
        for (var multipliers : List.of(Map.<Identifier, Double>of(), Map.of(BLOCK, 1.0))) {
            var result = new OreOverlayBuilder().build(Map.of(PLACED, source), CATALOG, multipliers);
            assertTrue(result.resources().isEmpty());
            assertEquals(0, result.skipped());
        }
    }

    @Test
    void missingAndInvalidPlacementsAreStillSkipped() {
        var builder = new OreOverlayBuilder();
        var missing = builder.build(Map.of(), CATALOG, Map.of(BLOCK, 0.5));
        assertTrue(missing.resources().isEmpty());
        assertEquals(1, missing.skipped());
        for (String json : List.of("{}", "{\"placement\":null}", "{\"placement\":{}}")) {
            JsonObject source = JsonParser.parseString(json).getAsJsonObject();
            var result = builder.build(Map.of(PLACED, source), CATALOG, Map.of(BLOCK, 0.5));
            assertTrue(result.resources().isEmpty());
            assertEquals(1, result.skipped());
            assertEquals(JsonParser.parseString(json), source);
        }
    }

    // Keep the previous deep-copy/serializer path as a compatibility reference.
    static String previousOverlay(JsonObject source, double multiplier) {
        JsonObject copy = source.deepCopy();
        JsonArray replacement = new JsonArray();
        JsonObject modifier = new JsonObject();
        modifier.addProperty("type", "are-you-dense:rate_scale");
        modifier.addProperty("multiplier", multiplier);
        replacement.add(modifier);
        copy.getAsJsonArray("placement").forEach(replacement::add);
        copy.add("placement", replacement);
        return new Gson().toJson(copy);
    }
}
