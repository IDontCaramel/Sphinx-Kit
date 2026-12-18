package net.caramel.sphinx.modules.density.worldgen;

import com.google.gson.JsonParser;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OreFeatureReaderTest {
    @Test
    void customPackKeepsNestedPathsScatteredOresAndExtraFields() throws Exception {
        var feature = Identifier.parse("pack:deep/custom");
        var placed = Identifier.parse("pack:veins/rare");
        var placedFile = WorldgenResourceIds.resourceId(placed, "worldgen/placed_feature");
        var json = """
                {"placement":[],"extra":{"name":"🌐","feature":"other:ignored"},"feature":"pack:deep/custom"}
                """;
        var pack = new OreOverlayResourceManager(ResourceManager.Empty.INSTANCE, Map.of(
                WorldgenResourceIds.resourceId(feature, "worldgen/feature"),
                """
                {"targets":[{"state":"pack:ore[lit=true]"}],"type":"minecraft:scattered_ore"}
                """,
                placedFile, json,
                Identifier.parse("pack:worldgen/feature/tree.json"), """
                {"type":"minecraft:tree","nested":{"type":"minecraft:ore"}}
                """,
                Identifier.parse("pack:worldgen/placed_feature/inline.json"), """
                {"feature":{"type":"minecraft:ore"},"placement":[]}
                """));
        var reader = new OreFeatureReader();
        var configured = reader.configured(pack);
        var placements = reader.placed(pack, configured);
        assertEquals(1, configured.size());
        assertEquals(Map.of(placed, JsonParser.parseString(json)), placements);
        var catalog = new OreFamilyDiscovery().discover(configured, placements, id -> true).catalog();
        var family = catalog.familyFor(Identifier.parse("pack:ore")).orElseThrow();
        var overlay = new OreOverlayBuilder().buildResolved(placements, catalog, Map.of(family, 2.5));
        assertEquals(OreOverlayBuilderTest.previousOverlay(placements.get(placed), 2.5), overlay.resources().get(placedFile));
        var merged = new OreOverlayResourceManager(pack, overlay.resources());
        var stack = merged.listResourceStacks("worldgen/placed_feature", id -> id.equals(placedFile)).get(placedFile);
        assertEquals(2, stack.size());
        assertSame(merged.getResource(placedFile).orElseThrow(), stack.getLast());
        assertEquals(1, pack.getResourceStack(placedFile).size());
    }

    @Test
    void bufferBoundariesAndReusedReaderKeepTheEntireDocument() throws Exception {
        var reader = new OreFeatureReader();
        for (int length : new int[]{8191, 8192, 8193, 65536, 100}) {
            String template = "{\"type\":\"minecraft:ore\",\"extra\":\"\"}";
            String json = template.substring(0, template.length() - 2) + "x".repeat(length - template.length()) + "\"}";
            var input = new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
            assertEquals(JsonParser.parseString(json), reader.candidate(input, "type", OreFamilyDiscovery::isOre));
        }
    }
}
