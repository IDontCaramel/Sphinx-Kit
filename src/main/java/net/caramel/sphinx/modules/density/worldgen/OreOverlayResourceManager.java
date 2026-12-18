package net.caramel.sphinx.modules.density.worldgen;

import net.minecraft.server.packs.*;
import net.minecraft.server.packs.resources.*;
import net.minecraft.resources.Identifier;

import java.util.*;
import java.util.stream.Stream;

public final class OreOverlayResourceManager implements ResourceManager {
    private final ResourceManager delegate;
    private final GeneratedResourcePack generatedPack;
    private final Map<Identifier, Resource> generatedResources;

    public OreOverlayResourceManager(ResourceManager delegate, Map<Identifier, String> generated) {
        this.delegate = delegate;
        this.generatedPack = new GeneratedResourcePack(generated);
        Map<Identifier, Resource> resources = new HashMap<>();
        generated.forEach((id, ignored) -> resources.put(id, new Resource(generatedPack, generatedPack.getResource(PackType.SERVER_DATA, id))));
        generatedResources = Map.copyOf(resources);
    }

    public ResourceManager delegate() {
        return delegate;
    }

    @Override
    public Set<String> getNamespaces() {
        Set<String> namespaces = new HashSet<>(delegate.getNamespaces());
        namespaces.addAll(generatedPack.getNamespaces(PackType.SERVER_DATA));
        return Set.copyOf(namespaces);
    }

    @Override
    public Optional<Resource> getResource(Identifier id) {
        return Optional.ofNullable(generatedResources.get(id)).or(() -> delegate.getResource(id));
    }

    @Override
    public List<Resource> getResourceStack(Identifier id) {
        List<Resource> resources = new ArrayList<>(delegate.getResourceStack(id));
        Resource generated = generatedResources.get(id);
        if (generated != null) resources.add(generated);
        return List.copyOf(resources);
    }

    @Override
    public Map<Identifier, Resource> listResources(String prefix, ResourceManager.Selector predicate) {
        var original = delegate.listResources(prefix, predicate);
        Map<Identifier, Resource> merged = null;
        for (var entry : generatedResources.entrySet()) {
            Identifier id = entry.getKey();
            if (!id.getPath().startsWith(prefix) || !predicate.isIncluded(id)) continue;
            if (merged == null) merged = new HashMap<>(original);
            merged.put(id, entry.getValue());
        }
        return merged == null ? original : Map.copyOf(merged);
    }

    @Override
    public Map<Identifier, List<Resource>> listResourceStacks(String prefix, ResourceManager.Selector predicate) {
        var original = delegate.listResourceStacks(prefix, predicate);
        Map<Identifier, List<Resource>> merged = null;
        for (var entry : generatedResources.entrySet()) {
            Identifier id = entry.getKey();
            if (!id.getPath().startsWith(prefix) || !predicate.isIncluded(id)) continue;
            if (merged == null) merged = new HashMap<>(original);
            List<Resource> stack = new ArrayList<>(original.getOrDefault(id, List.of()));
            stack.add(entry.getValue());
            merged.put(id, List.copyOf(stack));
        }
        return merged == null ? original : Map.copyOf(merged);
    }

    @Override
    public Stream<PackResources> listPacks() {
        return Stream.concat(delegate.listPacks(), Stream.of(generatedPack));
    }
}
