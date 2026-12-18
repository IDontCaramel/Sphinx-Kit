package net.caramel.sk.core;

import java.util.List;

/**
 * A feature compiled into Sphinx Kit. Each module owns its settings, commands, handlers and data. Its settings
 * live in its own table of {@code sphinx-kit.toml}, which the core reads and writes for it.
 *
 * @param <S> the module's settings, immutable or never changed once read
 */
public interface SkModule<S> {
	/** Stable ID, used as the module's table in {@code sphinx-kit.toml} and in {@code /sphinx-kit}. */
	String id();

	/** Name shown in status output, for example "Item Manager". */
	String name();

	SettingsFormat<S> format();

	/**
	 * Runs once at startup when the module is switched on and its settings are valid. Throwing marks the module
	 * failed, and the module then gets {@link #disabled}, so it must throw before it registers anything.
	 */
	void enable(S settings) throws Exception;

	/** Runs once at startup when the module is switched off or failed to start. */
	default void disabled() {
	}

	/** Settings to start with when the module's table is invalid at startup, or null to fail the module. */
	default S startupFallback() {
		return null;
	}

	/**
	 * Makes newly saved or reloaded settings current. Runs while the settings lock is held, so it must not block:
	 * no Discord, database or disk work.
	 */
	void apply(S settings);

	/** Follows a reload outside the settings lock and off the server thread, for slow work. Returns a short result. */
	default String reloaded() {
		return "ok";
	}

	/** Lines for {@code /sphinx-kit status}. Runs on the server thread, so it must not read files. Never includes secrets. */
	List<String> status();
}
