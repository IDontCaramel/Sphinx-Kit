package net.caramel.sphinx.core;

import java.nio.file.Path;
import java.util.List;

/** A feature compiled into Sphinx Kit. Each module owns its settings, commands, handlers and data. */
public interface SphinxModule {
	/** Stable ID used in {@code sphinx.toml} and {@code /sphinx}. */
	String id();

	/**
	 * Runs once at startup when the module is switched on. Throwing marks the module failed, and the
	 * module then gets {@link #disabled}, so it must throw before it registers anything.
	 */
	void enable(Path configDir) throws Exception;

	/** Runs once at startup when the module is switched off or failed to start. */
	default void disabled(Path configDir) {
	}

	/**
	 * Applies settings that are safe to change while running and returns a short result.
	 * Throws when the settings are invalid; the module then keeps its previous settings.
	 * Called off the server thread.
	 */
	String reload() throws Exception;

	/** Lines for {@code /sphinx status}. Never includes secrets. */
	List<String> status();
}
