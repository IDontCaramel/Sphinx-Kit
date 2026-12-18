package net.caramel.sphinx.modules.density.mixin;

import com.google.gson.JsonObject;
import net.caramel.sphinx.modules.density.DensityModule;
import net.caramel.sphinx.modules.density.worldgen.*;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.Executor;

@Mixin(RegistryDataLoader.class)
public abstract class RegistryLoaderMixin {
    @ModifyVariable(method = "load(Lnet/minecraft/server/packs/resources/ResourceManager;Ljava/util/List;Ljava/util/List;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;", at = @At("HEAD"), argsOnly = true)
    private static ResourceManager sphinx$installOreOverlay(ResourceManager manager, ResourceManager original,
            List<?> lookups, List<RegistryDataLoader.RegistryData<?>> registries, Executor executor) {
        if (!DensityModule.isActive() || manager instanceof OreOverlayResourceManager) return manager;

        // Dimensions and reloadable registries use the same loader but never consume this overlay.
        if (registries.stream().noneMatch(data -> data.key().equals(Registries.PLACED_FEATURE))) return manager;

        try {
            OreFeatureReader reader = new OreFeatureReader();
            Map<Identifier, JsonObject> configured = reader.configured(manager);
            Map<Identifier, JsonObject> placed = reader.placed(manager, configured);
            OreFamilyDiscovery.Result discovered = new OreFamilyDiscovery().discover(
                    configured,
                    placed,
                    BuiltInRegistries.BLOCK::containsKey
            );
            WorldgenState.publishCatalog(discovered.catalog());
            OreOverlayBuilder.Result overlay = new OreOverlayBuilder().buildResolved(
                    placed, discovered.catalog(), WorldgenState.activeMultipliers());
            DensityModule.LOGGER.info("discovered {} ore families and generated {} placed feature overrides", discovered.catalog().families().size(), overlay.resources().size());
            return overlay.resources().isEmpty() ? manager : new OreOverlayResourceManager(manager, overlay.resources());
        } catch (RuntimeException | IOException exception) {
            DensityModule.LOGGER.error("ore density worldgen overlay failed, using vanilla resources", exception);
            WorldgenState.publishCatalog(OreFamilyCatalog.empty());
            return manager;
        }
    }
}
