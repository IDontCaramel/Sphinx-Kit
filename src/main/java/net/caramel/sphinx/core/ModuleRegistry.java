package net.caramel.sphinx.core;

import net.caramel.sphinx.modules.density.DensityModule;
import net.caramel.sphinx.modules.locksmith.LocksmithModule;
import net.caramel.sphinx.modules.sentinel.SentinelModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The modules compiled into the jar, and the state each one started in. */
public final class ModuleRegistry {
	private static final Logger LOGGER = LoggerFactory.getLogger("sphinx");

	public enum State { ENABLED, DISABLED, FAILED }

	public record Entry(SphinxModule module, State state, String error) {
		public String id() {
			return module.id();
		}
	}

	/** Every module compiled into the jar, in startup order. Adding a feature means adding it here. */
	private static final List<SphinxModule> BUILT_IN = List.of(new LocksmithModule(), new SentinelModule(), new DensityModule());

	public static List<String> ids() {
		return BUILT_IN.stream().map(SphinxModule::id).toList();
	}

	private static volatile List<Entry> entries = List.of();

	private ModuleRegistry() {
	}

	/** Starts each module according to its switch. A module that fails leaves the others running. */
	public static void start(Map<String, Boolean> switches, Path configDir) {
		List<Entry> started = new ArrayList<>();
		for (SphinxModule module : BUILT_IN) {
			if (!switches.get(module.id())) {
				module.disabled(configDir);
				started.add(new Entry(module, State.DISABLED, null));
				LOGGER.info("Module {} is disabled", module.id());
				continue;
			}
			try {
				module.enable(configDir);
				started.add(new Entry(module, State.ENABLED, null));
				LOGGER.info("Module {} is enabled", module.id());
			} catch (Exception e) {
				LOGGER.error("Module {} failed to start and runs as if switched off", module.id(), e);
				// Off is the safe state: Locksmith, for one, still protects existing shop chests.
				module.disabled(configDir);
				started.add(new Entry(module, State.FAILED, String.valueOf(e.getMessage())));
			}
		}
		entries = List.copyOf(started);
	}

	public static List<Entry> entries() {
		return entries;
	}
}
