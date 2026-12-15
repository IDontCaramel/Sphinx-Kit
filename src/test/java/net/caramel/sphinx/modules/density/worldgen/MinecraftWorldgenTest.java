package net.caramel.sphinx.modules.density.worldgen;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MinecraftWorldgenTest {
    private static final Identifier DIAMOND = Identifier.parse("minecraft:diamond_ore");
    private static final Identifier DEEPSLATE = Identifier.parse("minecraft:deepslate_diamond_ore");
    private static final Identifier FEATURE = Identifier.parse("minecraft:ore_diamond_small");
    private static final Identifier PLACED = Identifier.parse("minecraft:ore_diamond");

    @Test
    void discoversAndScalesActualMinecraftOreData() throws Exception {
        JsonObject feature = vanillaJson("worldgen/feature/ore_diamond_small");
        JsonObject placed = vanillaJson("worldgen/placed_feature/ore_diamond");
        var result = new OreFamilyDiscovery().discover(Map.of(FEATURE, feature), Map.of(PLACED, placed),
                id -> id.equals(DIAMOND) || id.equals(DEEPSLATE));
        assertTrue(result.rejections().isEmpty(), result.rejections().toString());
        var family = result.catalog().familyFor(DIAMOND).orElseThrow();
        assertEquals(family, result.catalog().familyFor(DEEPSLATE).orElseThrow());
        assertEquals(List.of(PLACED), family.placedFeatureIds());

        var overlay = new OreOverlayBuilder().build(Map.of(PLACED, placed), result.catalog(), Map.of(DIAMOND, 0.5));
        var resourceId = WorldgenResourceIds.resourceId(PLACED, "worldgen/placed_feature");
        var generated = JsonParser.parseString(overlay.resources().get(resourceId)).getAsJsonObject();
        var modifiers = generated.getAsJsonArray("placement");
        assertEquals("are-you-dense:rate_scale", modifiers.get(0).getAsJsonObject().get("type").getAsString());
        assertEquals(0.5, modifiers.get(0).getAsJsonObject().get("multiplier").getAsDouble());
        assertEquals(placed.getAsJsonArray("placement").size() + 1, modifiers.size());
        for (int i = 0; i < placed.getAsJsonArray("placement").size(); i++) {
            assertEquals(placed.getAsJsonArray("placement").get(i), modifiers.get(i + 1));
        }
        assertEquals(placed.get("feature"), generated.get("feature"));
        assertTrue(new OreOverlayBuilder().build(Map.of(PLACED, placed), result.catalog(), Map.of()).resources().isEmpty());
    }

    @Test
    void placementModifierHandlesDisabledFractionalAndIncreasedRates() {
        BlockPos position = new BlockPos(8, -32, 8);
        for (int multiplier : new int[]{0, 1, 2, 10}) {
            var output = new ArrayList<BlockPos>();
            new RateScalePlacementModifier(multiplier).modify(null, RandomSource.create(123), position, output::add);
            assertEquals(multiplier, output.size());
            assertTrue(output.stream().allMatch(position::equals));
        }
        var output = new ArrayList<BlockPos>();
        var random = RandomSource.create(123);
        var modifier = new RateScalePlacementModifier(0.5);
        for (int i = 0; i < 10_000; i++) modifier.modify(null, random, position, output::add);
        assertTrue(output.size() > 4800 && output.size() < 5200, "fractional attempts: " + output.size());
    }

    private static JsonObject vanillaJson(String path) throws Exception {
        try (var input = MinecraftWorldgenTest.class.getResourceAsStream("/data/minecraft/" + path + ".json")) {
            assertNotNull(input, "Minecraft resource missing: " + path);
            return JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
