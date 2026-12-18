package net.caramel.sk.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The lines of {@code /sphinx-kit status}. Problems in the file as it is now come first, each with where it is, what
 * is wrong and what that means for the running server. Then each module's state and its own status. Composing
 * reads no file and shows no value from one.
 */
public final class ConfigDiagnostics {
	private static final Logger LOGGER = LoggerFactory.getLogger("sphinx-kit");

	private ConfigDiagnostics() {
	}

	/**
	 * @param inspection a read of the file made for this request
	 * @param moduleStatus each running module's own status lines
	 */
	public static List<String> status(ConfigStore store, ConfigStore.Inspection inspection,
			Function<ModuleRegistry.Entry, List<String>> moduleStatus) {
		List<String> lines = new ArrayList<>(problems(store, inspection));
		if (lines.isEmpty()) lines.add(SkConfig.SHOWN + ": no problems found");
		for (ModuleRegistry.Entry entry : store.entries()) {
			lines.add(entry.id() + ": " + ConfigStore.describe(entry, inspection.switches().get(entry.id())));
			if (entry.error() != null) lines.add("  error: " + entry.error());
			if (entry.state() == ModuleRegistry.State.DISABLED) continue;
			try {
				moduleStatus.apply(entry).forEach(line -> lines.add("  " + line));
			} catch (RuntimeException e) {
				LOGGER.error("The {} status failed", entry.module().name(), e);
				lines.add("  status unavailable, see the server log");
			}
		}
		return lines;
	}

	private static List<String> problems(ConfigStore store, ConfigStore.Inspection inspection) {
		List<String> lines = new ArrayList<>();
		Map<String, ConfigStore.Failure> failures = store.failures();
		SkConfig.Document document = inspection.document();
		ConfigStore.Failure fileFailure = failures.get("");
		if (!document.usable()) {
			String consequence = fileFailure != null ? " No settings were applied." : " A reload would apply no settings.";
			for (ConfigProblem problem : document.problems()) {
				lines.add(problem.where());
				lines.add(problem.detail() + consequence);
			}
		} else if (fileFailure != null) {
			for (ConfigProblem problem : fileFailure.problems()) {
				lines.add(problem.where());
				lines.add(problem.detail() + " No settings were applied.");
			}
			lines.add("The file is valid now. Run /sphinx-kit reload to apply it.");
		}
		for (ModuleRegistry.Entry entry : store.entries()) {
			lines.addAll(module(store, entry, inspection, failures.get(entry.id())));
		}
		return lines;
	}

	/** Problems and unapplied changes for one module. */
	private static List<String> module(ConfigStore store, ModuleRegistry.Entry entry, ConfigStore.Inspection inspection,
			ConfigStore.Failure failure) {
		String name = entry.module().name();
		SkConfig.Section section = inspection.sections().get(entry.id());
		List<String> lines = new ArrayList<>();

		if (failure != null) {
			failure.problems().forEach(problem -> add(lines, problem));
			lines.add(failure.atStartup()
					? name + " started with its default settings because its settings were invalid."
					: "Last reload failed for " + name + ". Previous settings remain active.");
		}
		List<ConfigProblem> onDisk = section == null ? List.of() : section.problems().stream()
				.filter(problem -> failure == null || !failure.problems().contains(problem))
				.toList();
		if (!onDisk.isEmpty()) {
			onDisk.forEach(problem -> add(lines, problem));
			lines.add(switch (entry.state()) {
				case ENABLED -> "A reload would keep the current " + name + " settings.";
				case FAILED -> name + " did not start. Fix this, then restart the server.";
				case DISABLED -> Boolean.TRUE.equals(inspection.switches().get(entry.id()))
						? name + " would not start after a restart."
						: name + " is switched off. Fix this before switching it on.";
			});
		}
		if (section == null || !section.valid()) return lines;

		if (failure != null) {
			lines.add("The " + name + " settings are valid now. Run /sphinx-kit reload to apply them.");
		} else if (entry.state() == ModuleRegistry.State.FAILED && !store.startupSection(entry.id()).valid()) {
			lines.add("The " + name + " settings are valid now. Restart the server to start " + name + ".");
		} else if (entry.state() == ModuleRegistry.State.ENABLED && !store.isApplied(entry.id(), section.raw())) {
			lines.add("The " + name + " settings in the file are not active yet. Run /sphinx-kit reload to apply them.");
		}
		return lines;
	}

	private static void add(List<String> lines, ConfigProblem problem) {
		lines.add(problem.where());
		lines.add(problem.detail());
	}
}
