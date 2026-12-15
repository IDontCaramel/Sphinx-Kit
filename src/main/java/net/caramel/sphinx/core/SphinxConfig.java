package net.caramel.sphinx.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.toml.TomlMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads {@code config/sphinx/sphinx.toml}: one switch per module. */
public final class SphinxConfig {
	private static final TomlMapper MAPPER = new TomlMapper();

	private SphinxConfig() {
	}

	/** Writes the default file first if there is none. Throws when the file is invalid. */
	public static Map<String, Boolean> load(Path file, List<String> moduleIds) throws IOException {
		if (Files.notExists(file)) {
			Files.createDirectories(file.getParent());
			Files.writeString(file, defaultText(moduleIds));
		}
		return parse(Files.readString(file), moduleIds);
	}

	static Map<String, Boolean> parse(String text, List<String> moduleIds) throws IOException {
		JsonNode root = MAPPER.readTree(text);
		Map<String, Boolean> switches = new LinkedHashMap<>();
		moduleIds.forEach(id -> switches.put(id, true));
		for (Iterator<String> names = root.fieldNames(); names.hasNext(); ) {
			String name = names.next();
			if (!name.equals("modules")) throw new IOException("unknown section [" + name + "]");
		}
		JsonNode modules = root.path("modules");
		if (modules.isMissingNode()) return switches;
		if (!modules.isObject()) throw new IOException("[modules] must be a table");
		for (Iterator<Map.Entry<String, JsonNode>> fields = modules.fields(); fields.hasNext(); ) {
			Map.Entry<String, JsonNode> field = fields.next();
			if (!switches.containsKey(field.getKey())) {
				throw new IOException("unknown module \"" + field.getKey() + "\", expected one of " + moduleIds);
			}
			if (!field.getValue().isBoolean()) {
				throw new IOException("modules." + field.getKey() + " must be true or false");
			}
			switches.put(field.getKey(), field.getValue().booleanValue());
		}
		return switches;
	}

	private static String defaultText(List<String> moduleIds) {
		StringBuilder text = new StringBuilder("""
				# Sphinx Kit modules. Changes take effect after a restart.
				# Each module keeps its own settings next to this file.

				[modules]
				""");
		moduleIds.forEach(id -> text.append(id).append(" = true\n"));
		return text.toString();
	}
}
