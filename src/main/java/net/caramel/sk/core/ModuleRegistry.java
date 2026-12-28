package net.caramel.sk.core;

import net.caramel.sk.modules.density.DensityModule;
import net.caramel.sk.modules.itemmanager.ItemManagerModule;
import net.caramel.sk.modules.lockout.LockoutModule;
import net.caramel.sk.modules.locksmith.LocksmithModule;
import net.caramel.sk.modules.sentinel.SentinelModule;
import net.caramel.sk.modules.soulbook.SoulbookModule;
import net.caramel.sk.modules.totem.TotemModule;
import net.caramel.sk.modules.towns.TownsModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/** The modules compiled into the jar, and the state each one started in. */
public final class ModuleRegistry {
	private static final Logger LOGGER = LoggerFactory.getLogger("sphinx-kit");

	public enum State { ENABLED, DISABLED, FAILED }

	public record Entry(SkModule<?> module, State state, String error) {
		public String id() {
			return module.id();
		}
	}

	/** Every module compiled into the jar, in startup order. Adding a feature means adding it here. */
	public static final List<SkModule<?>> BUILT_IN = List.of(
			new LocksmithModule(), new SentinelModule(), new DensityModule(), new ItemManagerModule(),
			new TownsModule(), new SoulbookModule(), new LockoutModule(), new TotemModule());

	private static volatile List<Entry> entries = List.of();

	private ModuleRegistry() {
	}

	/**
	 * Starts each module according to its switch, with the settings read at startup. A module that fails, or
	 * whose settings are invalid, runs as if switched off and leaves the others running.
	 */
	public static List<Entry> start(ConfigStore store) {
		List<Entry> started = new ArrayList<>();
		for (SkModule<?> module : BUILT_IN) started.add(start(module, store.startupSection(module.id())));
		entries = List.copyOf(started);
		store.started(entries);
		return entries;
	}

	private static <S> Entry start(SkModule<S> module, SkConfig.Section section) {
		if (!section.enabled()) {
			module.disabled();
			LOGGER.info("Module {} is disabled", module.id());
			return new Entry(module, State.DISABLED, null);
		}
		@SuppressWarnings("unchecked")
		S settings = (S) section.settings();
		if (!section.valid()) {
			section.problems().forEach(problem -> LOGGER.error("{}", problem));
			settings = module.startupFallback();
			if (settings == null) {
				LOGGER.error("Module {} has invalid settings and runs as if switched off", module.id());
				module.disabled();
				return new Entry(module, State.FAILED, "invalid settings in " + SkConfig.SHOWN + ", see /sphinx-kit status");
			}
			LOGGER.warn("Module {} has invalid settings and starts with its defaults", module.id());
		}
		try {
			module.enable(settings);
			LOGGER.info("Module {} is enabled", module.id());
			return new Entry(module, State.ENABLED, null);
		} catch (Exception e) {
			LOGGER.error("Module {} failed to start and runs as if switched off", module.id(), e);
			// Off is the safe state: Locksmith, for one, still protects existing shop chests.
			module.disabled();
			return new Entry(module, State.FAILED, String.valueOf(e.getMessage()));
		}
	}

	public static List<Entry> entries() {
		return entries;
	}
}
