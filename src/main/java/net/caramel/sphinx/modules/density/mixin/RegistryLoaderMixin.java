package net.caramel.sphinx.modules.density.mixin;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.caramel.sphinx.modules.density.DensityModule;
import net.caramel.sphinx.modules.density.worldgen.*;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.io.IOException;
import java.util.*;

@Mixin(RegistryDataLoader.class)
public abstract class RegistryLoaderMixin {
    @ModifyVariable(method = "load(Lnet/minecraft/server/packs/resources/ResourceManager;Ljava/util/List;Ljava/util/List;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), argsOnly = true)
    private static ResourceManager sphinx$installOreOverlay(ResourceManager manager) {
        if (!DensityModule.isActive() || manager instanceof OreOverlayResourceManager) return manager;

        try {
            Map<Identifier, JsonObject> configured = readJson(manager, "worldgen/feature");
            Map<Identifier, JsonObject> placed = readJson(manager, "worldgen/placed_feature");
            OreFamilyDiscovery.Result discovered = new OreFamilyDiscovery().discover(
                    configured,
                    placed,
                    BuiltInRegistries.BLOCK::containsKey
            );
            WorldgenState.publishCatalog(discovered.catalog());
            Map<Identifier, Double> active = new HashMap<>();
            discovered.catalog().families().forEach(family -> {
                double multiplier = WorldgenState.activeMultiplier(family);
                if (multiplier != 1.0) family.blockIds().forEach(block -> active.put(block, multiplier));
            });
            OreOverlayBuilder.Result overlay = new OreOverlayBuilder().build(placed, discovered.catalog(), active);
            DensityModule.LOGGER.info("discovered {} ore families and generated {} placed feature overrides", discovered.catalog().families().size(), overlay.resources().size());
            return overlay.resources().isEmpty() ? manager : new OreOverlayResourceManager(manager, overlay.resources());
        } catch (RuntimeException | IOException exception) {
            DensityModule.LOGGER.error("ore density worldgen overlay failed, using vanilla resources", exception);
            WorldgenState.publishCatalog(OreFamilyCatalog.empty());
            return manager;
        }
    }

    private static Map<Identifier, JsonObject> readJson(ResourceManager manager, String prefix) throws IOException {
        Map<Identifier, JsonObject> result = new HashMap<>();
        for (var entry : manager.listResources(prefix, id -> id.getPath().endsWith(".json")).entrySet()) {
            Identifier id = WorldgenResourceIds.registryId(entry.getKey(), prefix);
            Resource resource = entry.getValue();
            try (var reader = resource.openAsReader()) {
                result.put(id, JsonParser.parseReader(reader).getAsJsonObject());
            }
        }
        return result;
    }
}
