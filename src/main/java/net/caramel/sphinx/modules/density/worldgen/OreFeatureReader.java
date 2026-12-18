package net.caramel.sphinx.modules.density.worldgen;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/** Scans the effective data-pack resources, keeping full JSON only for ore candidates. */
public final class OreFeatureReader {
    private final ByteBuffer bytes = ByteBuffer.allocate(8192);
    private final CharBuffer chars = CharBuffer.allocate(bytes.capacity());
    private final CharsetDecoder utf8 = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE);

    public Map<Identifier, JsonObject> configured(ResourceManager manager) throws IOException {
        return read(manager, "worldgen/feature", "type", OreFamilyDiscovery::isOre);
    }

    public Map<Identifier, JsonObject> placed(ResourceManager manager, Map<Identifier, JsonObject> configured) throws IOException {
        return read(manager, "worldgen/placed_feature", "feature", reference -> {
            Identifier id = Identifier.tryParse(reference);
            return id != null && configured.containsKey(id);
        });
    }

    private Map<Identifier, JsonObject> read(ResourceManager manager, String prefix, String field,
                                             Predicate<String> matches) throws IOException {
        Map<Identifier, JsonObject> result = new HashMap<>();
        for (var entry : manager.listResources(prefix, id -> id.getPath().endsWith(".json")).entrySet()) {
            try (var input = entry.getValue().open()) {
                JsonObject json = candidate(input, field, matches);
                if (json != null) result.put(WorldgenResourceIds.registryId(entry.getKey(), prefix), json);
            }
        }
        return result;
    }

    JsonObject candidate(InputStream input, String field, Predicate<String> matches) throws IOException {
        byte[] buffer = bytes.array();
        int size = input.readNBytes(buffer, 0, buffer.length);
        if (size == buffer.length) {
            // Large packs use the original streaming parser. Discovery also checks the type and reference.
            var all = new SequenceInputStream(new ByteArrayInputStream(buffer), input);
            return JsonParser.parseReader(new InputStreamReader(all, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        // UTF-8 produces at most one UTF-16 code unit per byte, including replacements.
        utf8.reset().decode(bytes.clear().limit(size), chars.clear(), true);
        CharArrayReader json = new CharArrayReader(chars.array(), 0, chars.position());
        JsonReader reader = new JsonReader(json);
        reader.setStrictness(Strictness.LENIENT); // Same syntax as JsonParser.parseString.
        reader.beginObject();
        String value = null;
        while (reader.hasNext()) {
            if (reader.nextName().equals(field)) {
                if (reader.peek() == JsonToken.STRING) {
                    value = reader.nextString();
                    continue;
                }
                value = null;
            }
            reader.skipValue();
        }
        reader.endObject();
        if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("Unexpected trailing feature data");
        if (value == null || !matches.test(value)) return null;
        json.reset();
        return JsonParser.parseReader(json).getAsJsonObject();
    }
}
