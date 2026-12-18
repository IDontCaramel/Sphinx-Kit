package net.caramel.sk.core;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the combined {@code sphinx-kit.toml} from the settings files that came before it: the old switches,
 * each module's own file under {@code config/sphinx-kit/}, and the standalone mods' files. Preparing reads each
 * chosen file once and writes nothing.
 */
public final class LegacyImport {
	private LegacyImport() {
	}

	/**
	 * The combined file to write, checked to read back as the same settings.
	 *
	 * @param sources the file each module's settings came from, or "defaults"
	 */
	public record Candidate(String text, Map<String, Boolean> switches, Map<String, String> sources) {
	}

	/** An older file that cannot be imported. Nothing was written. */
	public static final class Failure extends Exception {
		private final List<ConfigProblem> problems;

		Failure(List<ConfigProblem> problems) {
			super(problems.getFirst().toString());
			this.problems = List.copyOf(problems);
		}

		public List<ConfigProblem> problems() {
			return problems;
		}
	}

	/**
	 * Prepares the combined file for a fresh install or a switches-only file. Every module is imported,
	 * switched off or not. For each, the first existing file of {@link SettingsFormat#legacy} is used, or the
	 * defaults when there is none.
	 *
	 * @param configRoot the server's {@code config} directory
	 */
	public static Candidate prepare(Path configRoot, SkConfig.Document current, List<SkConfig.ModuleFormat> modules,
			SettingsFiles io) throws Failure {
		if (!current.usable() || current.layout() == SkConfig.Layout.COMBINED) {
			throw new IllegalArgumentException("only a fresh install or a switches-only file is imported");
		}
		Map<String, Boolean> switches = SkConfig.switches(current, modules);
		TomlFiles.Table root = new TomlFiles.Table();
		Map<String, String> sources = new LinkedHashMap<>();
		Map<String, String> expected = new LinkedHashMap<>();
		List<ConfigProblem> problems = new ArrayList<>();
		for (SkConfig.ModuleFormat module : modules) {
			TomlFiles.Table table = root.table(module.id()).put("enabled", switches.get(module.id()));
			String written = importModule(configRoot, module, module.format(), table, sources, problems, io);
			if (written != null) expected.put(module.id(), written);
		}
		if (!problems.isEmpty()) throw new Failure(problems);

		String text = TomlFiles.render(root);
		SkConfig.Document combined = SkConfig.parse(text, modules);
		for (SkConfig.ModuleFormat module : modules) {
			SkConfig.Section section = combined.usable() ? SkConfig.section(combined, module) : null;
			if (section == null || !section.valid() || section.enabled() != switches.get(module.id())
					|| !written(module.format(), section.settings()).equals(expected.get(module.id()))) {
				throw new Failure(List.of(ConfigProblem.ofFile(SkConfig.SHOWN, "Sphinx Kit could not convert the " + module.name()
						+ " settings without changing them. No files were changed")));
			}
		}
		return new Candidate(text, switches, sources);
	}

	/** Imports one module into {@code table}, returning its settings as written, or null after adding problems. */
	private static <S> String importModule(Path configRoot, SkConfig.ModuleFormat module, SettingsFormat<S> format,
			TomlFiles.Table table, Map<String, String> sources, List<ConfigProblem> problems, SettingsFiles io) {
		S settings = null;
		String from = "defaults";
		for (SettingsFormat.LegacySource<S> source : format.legacy()) {
			Path file = configRoot.resolve(source.file());
			if (!io.exists(file) && source.file().startsWith("sphinx-kit/")) {
				file = configRoot.resolve("sphinx/" + source.file().substring("sphinx-kit/".length()));
			}
			if (!io.exists(file)) continue;
			String shown = "config/" + configRoot.relativize(file).toString().replace('\\', '/');
			String text;
			JsonNode tree;
			try {
				text = io.read(file);
			} catch (IOException e) {
				problems.add(ConfigProblem.ofFile(shown, "Could not read the file: " + SettingsFiles.reason(e)));
				return null;
			}
			try {
				tree = TomlFiles.parse(text);
			} catch (TomlFiles.SyntaxException e) {
				problems.add(new ConfigProblem(shown, e.line(), e.column(), module.name(), null, "Invalid TOML"));
				return null;
			}
			try {
				settings = source.parse().parse(SettingsTable.of(List.of(), tree));
			} catch (SettingsException e) {
				e.issues().forEach(issue -> problems.add(ConfigProblem.at(shown, text, module.name(), issue.path(), issue.message())));
				return null;
			}
			from = shown;
			break;
		}
		if (settings == null) settings = format.defaults();
		sources.put(module.id(), from);
		format.write().write(settings, table);
		return written(format, settings);
	}

	@SuppressWarnings("unchecked")
	private static <S> String written(SettingsFormat<S> format, Object settings) {
		TomlFiles.Table root = new TomlFiles.Table();
		format.write().write((S) settings, root.table("module"));
		return TomlFiles.render(root);
	}
}
