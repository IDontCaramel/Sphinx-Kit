package net.caramel.sphinx.modules.density.worldgen;

import com.google.gson.*;
import net.minecraft.resources.Identifier;

import java.util.*;

public final class OreOverlayBuilder {
    private static final Gson GSON = new Gson();

    public record Result(Map<Identifier, String> resources, int skipped) {}

    public Result build(Map<Identifier, JsonObject> placedFeatures,
                        OreFamilyCatalog catalog,
                        Map<Identifier, Double> activeMultipliers) {
        Map<OreFamily, Double> resolved = new HashMap<>();
        for (OreFamily family : catalog.families()) {
            for (Identifier block : family.blockIds()) {
                Double multiplier = activeMultipliers.get(block);
                if (multiplier != null) {
                    resolved.put(family, multiplier);
                    break;
                }
            }
        }
        return buildResolved(placedFeatures, catalog, resolved);
    }

    public Result buildResolved(Map<Identifier, JsonObject> placedFeatures,
                                OreFamilyCatalog catalog,
                                Map<OreFamily, Double> activeMultipliers) {
        Map<Identifier, String> generated = new TreeMap<>(Comparator.comparing(Identifier::toString));
        int skipped = 0;
        for (OreFamily family : catalog.families()) {
            double multiplier = activeMultipliers.getOrDefault(family, 1.0);
            if (Double.compare(multiplier, 1.0) == 0) continue;
            for (Identifier placedId : family.placedFeatureIds()) {
                JsonObject source = placedFeatures.get(placedId);
                if (source == null) { skipped++; continue; }
                try {
                    JsonArray placement = source.has("placement") && source.get("placement").isJsonArray()
                            ? source.getAsJsonArray("placement") : null;
                    if (placement == null) { skipped++; continue; }
                    // Only the top-level placement array changes. Shared children are read only
                    // and serialized immediately, so copying their entire trees is unnecessary.
                    JsonObject copy = new JsonObject();
                    source.entrySet().forEach(entry -> copy.add(entry.getKey(), entry.getValue()));
                    JsonArray replacement = new JsonArray();
                    JsonObject modifier = new JsonObject();
                    modifier.addProperty("type", "are-you-dense:rate_scale");
                    modifier.addProperty("multiplier", multiplier);
                    replacement.add(modifier);
                    placement.forEach(replacement::add);
                    copy.add("placement", replacement);
                    Identifier resourceId = WorldgenResourceIds.resourceId(placedId, "worldgen/placed_feature");
                    generated.put(resourceId, GSON.toJson(copy));
                } catch (RuntimeException ignored) {
                    skipped++;
                }
            }
        }
        return new Result(Map.copyOf(generated), skipped);
    }
}
