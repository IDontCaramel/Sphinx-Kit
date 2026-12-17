package net.caramel.sphinx.core;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Owns {@code config/sphinx/sphinx.toml} while the server runs. Reloads and every settings edit, from Minecraft
 * or Discord commands, take the same lock, read the latest file, and replace it in one step, so no writer can
 * overwrite another's change. Modules own their defaults, validation and behavior.
 */
public final class ConfigStore {
	private static final Logger LOGGER = LoggerFactory.getLogger("sphinx");
	/** Key in {@link #failed} for a problem with the whole file. */
	private static final String FILE = "";
	private static volatile ConfigStore current;

	private final Path file;
	private final List<SphinxConfig.ModuleFormat> modules;
	private final SettingsFiles io;
	private final Object lock = new Object();
	private final Map<String, SphinxConfig.Section> startup;
	private volatile List<ModuleRegistry.Entry> entries = List.of();

	/** Module switches as last read, which apply at the next restart. */
	private volatile Map<String, Boolean> savedSwitches;
	/** Each running module's table, without {@code enabled}, as last applied. */
	private final Map<String, JsonNode> applied = new ConcurrentHashMap<>();
	/** Settings that could not be applied, by module ID, until a later apply succeeds. */
	private final Map<String, Failure> failed = new ConcurrentHashMap<>();

	/**
	 * Settings that could not be applied. At startup that leaves a module on its fallback settings; on a reload,
	 * the module keeps its previous settings.
	 */
	public record Failure(boolean atStartup, List<ConfigProblem> problems) {
		public Failure {
			problems = List.copyOf(problems);
		}
	}

	private ConfigStore(Path file, List<SphinxConfig.ModuleFormat> modules, SettingsFiles io, SphinxConfig.Document document) {
		this.file = file;
		this.modules = List.copyOf(modules);
		this.io = io;
		this.savedSwitches = SphinxConfig.switches(document, modules);
		Map<String, SphinxConfig.Section> sections = new LinkedHashMap<>();
		modules.forEach(module -> sections.put(module.id(), SphinxConfig.section(document, module)));
		this.startup = Map.copyOf(sections);
	}

	/** The store of the running server. */
	public static ConfigStore current() {
		return current;
	}

	/**
	 * Reads the settings at startup, setting up the combined file from older ones first when there is none yet.
	 * Throws with a message safe for the log when the server must not start: a file that cannot be read or parsed,
	 * unclear module switches, or an older file that cannot be imported.
	 *
	 * @param configRoot the server's {@code config} directory
	 */
	public static ConfigStore open(Path configRoot, List<? extends SphinxModule<?>> builtIn, SettingsFiles io) {
		List<SphinxConfig.ModuleFormat> modules = builtIn.stream()
				.map(module -> new SphinxConfig.ModuleFormat(module.id(), module.name(), module.format())).toList();
		Path file = configRoot.resolve("sphinx/sphinx.toml");
		SphinxConfig.Document document = SphinxConfig.read(file, modules, io);
		if (!document.usable()) {
			throw startupFailure(document.problems(), "Fix the file and start the server again. Nothing was changed.");
		}
		if (document.layout() != SphinxConfig.Layout.COMBINED) {
			LegacyImport.Candidate candidate;
			try {
				candidate = LegacyImport.prepare(configRoot, document, modules, io);
			} catch (LegacyImport.Failure e) {
				throw startupFailure(e.problems(), "Fix the file named, or move it away to use that module's defaults, then start again. No files were changed.");
			}
			try {
				migrate(file, modules, io, document, candidate);
			} catch (IOException e) {
				throw startupFailure(List.of(ConfigProblem.ofFile(SphinxConfig.SHOWN, "Could not write the file: " + e.getMessage())),
						"The older files were left as they were; starting again retries the setup.");
			}
			document = SphinxConfig.parse(candidate.text(), modules);
		}
		ConfigStore store = new ConfigStore(file, modules, io, document);
		current = store;
		return store;
	}

	private static IllegalStateException startupFailure(List<ConfigProblem> problems, String advice) {
		problems.forEach(problem -> LOGGER.error("{}", problem));
		return new IllegalStateException("Sphinx Kit cannot start: "
				+ problems.stream().map(ConfigProblem::toString).collect(Collectors.joining(" ")) + " " + advice);
	}

	/** Backs up a switches-only file, then writes the combined file in its place. Safe to repeat after a crash. */
	private static void migrate(Path file, List<SphinxConfig.ModuleFormat> modules, SettingsFiles io, SphinxConfig.Document document,
			LegacyImport.Candidate candidate) throws IOException {
		Path backup = null;
		if (document.layout() == SphinxConfig.Layout.SWITCHES_ONLY) backup = backup(file, io);
		replace(file, modules, io, document.text(), candidate.text());
		LOGGER.info("Set up {} from {}. {}The older files were left in place and are no longer read.", SphinxConfig.SHOWN,
				candidate.sources().entrySet().stream().map(e -> e.getKey() + ": " + e.getValue()).collect(Collectors.joining(", ")),
				backup == null ? "" : "The old switches are saved in " + backup.getFileName() + ". ");
	}

	/** An exact copy of the switches file under a name no earlier backup has, or the earlier backup when identical. */
	private static Path backup(Path file, SettingsFiles io) throws IOException {
		for (int n = 0; ; n++) {
			Path target = file.resolveSibling(n == 0 ? "sphinx.toml.switches.bak" : "sphinx.toml.switches-" + n + ".bak");
			if (io.exists(target)) {
				if (io.sameContent(file, target)) return target;
				continue;
			}
			Path staged = target.resolveSibling(target.getFileName() + ".tmp");
			try {
				io.copy(file, staged);
				io.moveNew(staged, target);
			} finally {
				io.delete(staged);
			}
			return target;
		}
	}

	/**
	 * Writes {@code text} beside the file, checks that it reads back as written, and moves it over the file,
	 * unless the file no longer holds {@code expected} (null for no file), so a change made meanwhile is kept.
	 */
	private static void replace(Path file, List<SphinxConfig.ModuleFormat> modules, SettingsFiles io, String expected, String text) throws IOException {
		Path staged = file.resolveSibling(file.getFileName() + ".tmp");
		try {
			io.write(staged, text);
			if (!io.read(staged).equals(text) || !SphinxConfig.parse(text, modules).usable()) {
				throw new IOException("the new file did not read back as written");
			}
			String now = io.exists(file) ? io.read(file) : null;
			if (!Objects.equals(now, expected)) throw new IOException("the file changed on disk while saving; run the command again");
			io.replace(staged, file);
		} finally {
			io.delete(staged);
		}
	}

	/** The modules as they started. */
	public List<ModuleRegistry.Entry> entries() {
		return entries;
	}

	/** Each module's table as read at startup. */
	public SphinxConfig.Section startupSection(String id) {
		return startup.get(id);
	}

	/** Records what each module started with, once the registry has started them. */
	public void started(List<ModuleRegistry.Entry> entries) {
		this.entries = List.copyOf(entries);
		for (ModuleRegistry.Entry entry : entries) {
			SphinxConfig.Section section = startup.get(entry.id());
			if (entry.state() != ModuleRegistry.State.ENABLED) continue;
			if (section.valid()) applied.put(entry.id(), section.raw());
			else failed.put(entry.id(), new Failure(true, section.problems()));
		}
	}

	public Map<String, Boolean> savedSwitches() {
		return savedSwitches;
	}

	/** Settings that could not be applied, by module ID, with "" for the whole file. */
	public Map<String, Failure> failures() {
		return Map.copyOf(failed);
	}

	/** Whether {@code raw} is what the module is running with. */
	public boolean isApplied(String id, JsonNode raw) {
		return raw.equals(applied.get(id));
	}

	/**
	 * Reads the file again and applies it. A file that cannot be read or parsed changes nothing. A module whose
	 * table is invalid keeps its last valid settings while the others apply. Switches wait for a restart.
	 * Reads the file once. Call it off the server thread: modules may reconnect to Discord afterwards.
	 */
	public List<String> reloadAll() {
		Map<String, String> lines = new LinkedHashMap<>();
		List<SphinxModule<?>> reloaded = new ArrayList<>();
		synchronized (lock) {
			SphinxConfig.Document document = readForReload();
			if (!document.usable()) {
				failed.put(FILE, new Failure(false, document.problems()));
				document.problems().forEach(problem -> LOGGER.error("Reload kept every setting: {}", problem));
				List<String> result = new ArrayList<>();
				document.problems().forEach(problem -> result.add(problem.where() + ": " + problem.detail()));
				result.add("No settings were applied.");
				return result;
			}
			failed.remove(FILE);
			savedSwitches = SphinxConfig.switches(document, modules);
			lines.put(FILE, SphinxConfig.SHOWN + ": ok");
			for (ModuleRegistry.Entry entry : entries) {
				if (entry.state() != ModuleRegistry.State.ENABLED) {
					lines.put(entry.id(), entry.id() + ": " + describe(entry));
					continue;
				}
				String problem = applyLocked(entry.module(), document);
				if (problem != null) lines.put(entry.id(), entry.id() + ": " + problem + " Kept the previous settings.");
				else reloaded.add(entry.module());
			}
		}
		for (SphinxModule<?> module : reloaded) lines.put(module.id(), module.id() + ": " + afterReload(module));
		return List.copyOf(lines.values());
	}

	/** Reloads one running module, as {@code /sentinel reload} does. Returns a short result. */
	public String reload(String id) {
		SphinxModule<?> module = module(id);
		synchronized (lock) {
			SphinxConfig.Document document = readForReload();
			if (!document.usable()) {
				failed.put(FILE, new Failure(false, document.problems()));
				document.problems().forEach(problem -> LOGGER.error("Reload of {} kept its settings: {}", id, problem));
				return document.problems().getFirst().where() + ": " + document.problems().getFirst().detail() + " Kept the previous settings.";
			}
			failed.remove(FILE);
			String problem = applyLocked(module, document);
			if (problem != null) return problem + " Kept the previous settings.";
		}
		return afterReload(module);
	}

	private SphinxConfig.Document readForReload() {
		SphinxConfig.Document document = SphinxConfig.read(file, modules, io);
		if (document.layout() == SphinxConfig.Layout.FRESH) {
			return new SphinxConfig.Document(null, null, null, List.of(ConfigProblem.ofFile(SphinxConfig.SHOWN, "Could not read the file: the file does not exist")));
		}
		return document;
	}

	/** Applies one module's table from a usable document. Returns the first problem, or null. Hold {@link #lock}. */
	private String applyLocked(SphinxModule<?> module, SphinxConfig.Document document) {
		SphinxConfig.Section section = SphinxConfig.section(document, format(module.id()));
		if (!section.valid()) {
			failed.put(module.id(), new Failure(false, section.problems()));
			section.problems().forEach(problem -> LOGGER.error("Reload kept the {} settings: {}", module.name(), problem));
			return section.problems().getFirst().detail();
		}
		applied.put(module.id(), section.raw());
		failed.remove(module.id());
		apply(module, section.settings());
		return null;
	}

	private static String afterReload(SphinxModule<?> module) {
		try {
			return module.reloaded();
		} catch (RuntimeException e) {
			LOGGER.error("Applying the {} settings failed", module.name(), e);
			return "applying the settings failed, see the server log";
		}
	}

	/**
	 * Changes some of a running module's settings in the file and applies them. {@code change} turns the module's
	 * table as saved into edits; it runs while no reload or other edit can interfere. Returns null on success, or
	 * why nothing was changed. Refuses when the module's table on disk differs from what it runs with, so an
	 * operator's unapplied edit is never overwritten.
	 */
	public String edit(String id, Function<JsonNode, List<TomlEdit>> change) {
		SphinxConfig.ModuleFormat format = format(id);
		synchronized (lock) {
			String text;
			try {
				text = io.read(file);
			} catch (IOException e) {
				return "could not read " + SphinxConfig.SHOWN + ": " + SettingsFiles.reason(e);
			}
			SphinxConfig.Document document = SphinxConfig.parse(text, modules);
			if (!document.usable()) return SphinxConfig.SHOWN + " has errors, see /sphinx status; fix them and run /sphinx reload first";
			SphinxConfig.Section section = SphinxConfig.section(document, format);
			if (!section.valid() || !isApplied(id, section.raw())) {
				return "the " + format.name() + " settings in " + SphinxConfig.SHOWN + " changed since they were applied; run /sphinx reload first";
			}
			String next;
			try {
				next = TomlText.apply(text, change.apply(section.raw()));
			} catch (IOException e) {
				return e.getMessage();
			}
			SphinxConfig.Document edited = SphinxConfig.parse(next, modules);
			SphinxConfig.Section result = edited.usable() ? SphinxConfig.section(edited, format) : null;
			if (result == null || !result.valid()) return "the change would leave invalid settings, nothing was saved";
			try {
				replace(file, modules, io, text, next);
			} catch (IOException e) {
				LOGGER.error("Could not save {}: {}", SphinxConfig.SHOWN, e.getMessage());
				return "could not save " + SphinxConfig.SHOWN + ": " + e.getMessage();
			}
			applied.put(id, result.raw());
			failed.remove(id);
			apply(module(id), result.settings());
			return null;
		}
	}

	/** Reads the file for {@code /sphinx status} without applying anything. Takes no lock and writes nothing. */
	public Inspection inspect() {
		SphinxConfig.Document document = readForReload();
		Map<String, SphinxConfig.Section> sections = new LinkedHashMap<>();
		if (!document.usable()) return new Inspection(document, sections, savedSwitches);
		modules.forEach(module -> sections.put(module.id(), SphinxConfig.section(document, module)));
		return new Inspection(document, sections, SphinxConfig.switches(document, modules));
	}

	/**
	 * One read of the file: the document, each module's table when the document is usable, and the switches it
	 * saves for the next restart, or the last read ones when it is not usable.
	 */
	public record Inspection(SphinxConfig.Document document, Map<String, SphinxConfig.Section> sections, Map<String, Boolean> switches) {
	}

	/** A module's state, with the switch saved for the next restart when it differs. */
	public String describe(ModuleRegistry.Entry entry) {
		return describe(entry, savedSwitches.get(entry.id()));
	}

	static String describe(ModuleRegistry.Entry entry, Boolean saved) {
		String state = entry.state().name().toLowerCase();
		boolean running = entry.state() != ModuleRegistry.State.DISABLED;
		if (saved != null && saved != running) state += " (" + (saved ? "enabled" : "disabled") + " after restart)";
		return state;
	}

	private SphinxModule<?> module(String id) {
		return entries.stream().filter(entry -> entry.id().equals(id)).findFirst().orElseThrow().module();
	}

	private SphinxConfig.ModuleFormat format(String id) {
		return modules.stream().filter(module -> module.id().equals(id)).findFirst().orElseThrow();
	}

	@SuppressWarnings("unchecked")
	private static <S> void apply(SphinxModule<S> module, Object settings) {
		module.apply((S) settings);
	}
}
