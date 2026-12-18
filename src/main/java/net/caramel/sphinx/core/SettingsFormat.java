package net.caramel.sphinx.core;

import java.util.List;

/**
 * How one module's table in {@code sphinx.toml} reads and writes, and where its settings lived before.
 *
 * @param parse reads the module's table, without its {@code enabled} switch. An empty table gives the defaults.
 * @param write writes every setting into the module's table, so a fresh file shows them all.
 * @param legacy older settings files, most preferred first, imported once when the combined file is set up.
 */
public record SettingsFormat<S>(Parser<S> parse, Writer<S> write, List<LegacySource<S>> legacy) {
	@FunctionalInterface
	public interface Parser<S> {
		S parse(SettingsTable table) throws SettingsException;
	}

	@FunctionalInterface
	public interface Writer<S> {
		void write(S settings, TomlFiles.Table table);
	}

	/** A settings file from before the combined file, relative to the server's {@code config} directory. */
	public record LegacySource<S>(String file, Parser<S> parse) {
	}

	public S defaults() {
		try {
			return parse.parse(SettingsTable.of(List.of(), null));
		} catch (SettingsException e) {
			throw new IllegalStateException("defaults do not parse", e);
		}
	}
}
