package net.caramel.sk.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Reads {@code config/sphinx-kit/sphinx-kit.toml}, which holds a table per module with its {@code enabled} switch and
 * settings. Reading never writes: setting up the file from older ones is {@link LegacyImport}'s job.
 */
public final class SkConfig {
	/** The file as status and errors show it, relative to the server directory. */
	public static final String SHOWN = "config/sphinx-kit/sphinx-kit.toml";

	private SkConfig() {
	}

	/** No file yet; the old file with only {@code [modules]} switches; or one table per module. */
	public enum Layout { FRESH, SWITCHES_ONLY, COMBINED }

	/** A module as the settings file knows it. */
	public record ModuleFormat(String id, String name, SettingsFormat<?> format) {
	}

	/** What one read of the file found. With problems, nothing in it may be used. */
	public record Document(Layout layout, String text, ObjectNode root, List<ConfigProblem> problems) {
		public Document {
			problems = List.copyOf(problems);
		}

		public boolean usable() {
			return problems.isEmpty();
		}
	}

	/**
	 * One module's table in a combined file. {@code raw} is the table without {@code enabled}; {@code settings}
	 * is null when there are problems.
	 */
	public record Section(ModuleFormat module, boolean enabled, JsonNode raw, Object settings, List<ConfigProblem> problems) {
		public Section {
			problems = List.copyOf(problems);
		}

		public boolean valid() {
			return problems.isEmpty();
		}
	}

	public static Document read(Path file, List<ModuleFormat> modules, SettingsFiles io) {
		if (!io.exists(file)) return new Document(Layout.FRESH, null, null, List.of());
		String text;
		try {
			text = io.read(file);
		} catch (IOException e) {
			return new Document(null, null, null, List.of(ConfigProblem.ofFile(SHOWN, "Could not read the file: " + SettingsFiles.reason(e))));
		}
		return parse(text, modules);
	}

	public static Document parse(String text, List<ModuleFormat> modules) {
		ObjectNode root;
		try {
			root = TomlFiles.parse(text);
		} catch (TomlFiles.SyntaxException e) {
			return new Document(null, text, null, List.of(new ConfigProblem(SHOWN, e.line(), e.column(), null, null, "Invalid TOML")));
		}
		Set<String> ids = modules.stream().map(ModuleFormat::id).collect(Collectors.toSet());
		List<ConfigProblem> problems = new ArrayList<>();
		boolean switches = root.has("modules");
		boolean tables = modules.stream().anyMatch(module -> root.has(module.id()));
		for (Iterator<String> names = root.fieldNames(); names.hasNext(); ) {
			String name = names.next();
			if (!ids.contains(name) && !name.equals("modules")) {
				problems.add(ConfigProblem.at(SHOWN, text, null, List.of(name), "is not a Sphinx Kit module, expected one of " + ids(modules)));
			}
		}
		if (switches && tables) {
			problems.add(ConfigProblem.at(SHOWN, text, null, List.of("modules"), "is the old switch table and cannot be mixed with module tables. "
					+ "Move each switch to enabled in its module's table, then delete [modules]"));
		} else if (switches) {
			JsonNode table = root.get("modules");
			if (!table.isObject()) {
				problems.add(ConfigProblem.at(SHOWN, text, null, List.of("modules"), "must be a table"));
			} else {
				for (Iterator<Map.Entry<String, JsonNode>> it = table.fields(); it.hasNext(); ) {
					Map.Entry<String, JsonNode> entry = it.next();
					List<String> path = List.of("modules", entry.getKey());
					if (!ids.contains(entry.getKey())) problems.add(ConfigProblem.at(SHOWN, text, null, path, "is not a Sphinx Kit module, expected one of " + ids(modules)));
					else if (!entry.getValue().isBoolean()) problems.add(ConfigProblem.at(SHOWN, text, null, path, "must be true or false"));
				}
			}
		} else if (!tables && problems.isEmpty()) {
			problems.add(ConfigProblem.ofFile(SHOWN, "The file has no module tables. Add them, or move the file away to set it up again from the module files"));
		} else {
			for (ModuleFormat module : modules) {
				JsonNode table = root.get(module.id());
				if (table == null) continue;
				if (!table.isObject()) {
					problems.add(ConfigProblem.at(SHOWN, text, module.name(), List.of(module.id()), "must be a table"));
				} else if (table.has("enabled") && !table.get("enabled").isBoolean()) {
					problems.add(ConfigProblem.at(SHOWN, text, module.name(), List.of(module.id(), "enabled"), "must be true or false"));
				}
			}
		}
		return new Document(switches && !tables ? Layout.SWITCHES_ONLY : Layout.COMBINED, text, root, problems);
	}

	/** The startup switch of each module. Absent switches are on, as in every earlier file. */
	public static Map<String, Boolean> switches(Document document, List<ModuleFormat> modules) {
		Map<String, Boolean> switches = new LinkedHashMap<>();
		for (ModuleFormat module : modules) {
			JsonNode value = switch (document.layout()) {
				case FRESH -> null;
				case SWITCHES_ONLY -> document.root().path("modules").get(module.id());
				case COMBINED -> document.root().path(module.id()).get("enabled");
			};
			switches.put(module.id(), value == null || value.booleanValue());
		}
		return switches;
	}

	/** Reads one module's table from a usable combined document. */
	public static Section section(Document document, ModuleFormat module) {
		JsonNode table = document.root().get(module.id());
		ObjectNode raw = table == null ? document.root().objectNode() : ((ObjectNode) table).deepCopy();
		boolean enabled = !raw.has("enabled") || raw.get("enabled").booleanValue();
		raw.remove("enabled");
		try {
			Object settings = module.format().parse().parse(SettingsTable.of(List.of(module.id()), raw));
			return new Section(module, enabled, raw, settings, List.of());
		} catch (SettingsException e) {
			List<ConfigProblem> problems = e.issues().stream()
					.map(issue -> ConfigProblem.at(SHOWN, document.text(), module.name(), issue.path(), issue.message())).toList();
			return new Section(module, enabled, raw, null, problems);
		}
	}

	private static String ids(List<ModuleFormat> modules) {
		return modules.stream().map(ModuleFormat::id).collect(Collectors.joining(", "));
	}
}
