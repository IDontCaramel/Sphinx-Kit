package net.caramel.sk.modules.density.worldgen;

import net.minecraft.server.packs.*;
import net.minecraft.server.packs.resources.*;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.resources.Identifier;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class GeneratedResourcePack implements PackResources {
    private final Map<Identifier, byte[]> resources;

    public GeneratedResourcePack(Map<Identifier, String> resources) {
        Map<Identifier, byte[]> bytes = new HashMap<>();
        resources.forEach((id, json) -> bytes.put(id, json.getBytes(StandardCharsets.UTF_8)));
        this.resources = Map.copyOf(bytes);
    }

    @Override
    public IoSupplier<InputStream> getRootResource(String... path) {
        return null;
    }

    @Override
    public IoSupplier<InputStream> getResource(PackType type, Identifier id) {
        if (type != PackType.SERVER_DATA) return null;
        byte[] bytes = resources.get(id);
        return bytes == null ? null : () -> new ByteArrayInputStream(bytes);
    }

    @Override
    public void listResources(PackType type, String namespace, String prefix, ResourceOutput consumer) {
        if (type != PackType.SERVER_DATA) return;
        resources.forEach((id, bytes) -> {
            if (id.getNamespace().equals(namespace) && id.getPath().startsWith(prefix)) {
                consumer.accept(id, () -> new ByteArrayInputStream(bytes));
            }
        });
    }

    @Override
    public Set<String> getNamespaces(PackType type) {
        if (type != PackType.SERVER_DATA) return Set.of();
        Set<String> namespaces = new HashSet<>();
        resources.keySet().forEach(id -> namespaces.add(id.getNamespace()));
        return Set.copyOf(namespaces);
    }

    @Override
    public <T> T getMetadataSection(MetadataSectionType<T> reader) {
        return null;
    }

    @Override
    public PackLocationInfo location() {
        return new PackLocationInfo("sphinx-kit:density_generated",
                net.minecraft.network.chat.Component.literal("Sphinx Kit ore density"),
                net.minecraft.server.packs.repository.PackSource.BUILT_IN, Optional.empty());
    }

    @Override
    public void close() {
    }
}
