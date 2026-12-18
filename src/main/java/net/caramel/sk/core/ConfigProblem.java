package net.caramel.sk.core;

import java.util.List;

/**
 * Something wrong with a settings file, safe to show in chat and logs: it never holds a value from the file.
 *
 * @param file the file, relative to the server directory
 * @param line 1-based, or 0 when no position is known
 * @param module the module's display name, or null for the whole file
 * @param path the setting path, or null for the whole file
 */
public record ConfigProblem(String file, int line, int column, String module, List<String> path, String message) {
	public ConfigProblem {
		path = path == null ? null : List.copyOf(path);
	}

	public static ConfigProblem ofFile(String file, String message) {
		return new ConfigProblem(file, 0, 0, null, null, message);
	}

	/** A setting problem in {@code text}, at the position where the setting is written when that can be found. */
	public static ConfigProblem at(String file, String text, String module, List<String> path, String message) {
		int[] position = TomlText.locate(text, path);
		return position == null ? new ConfigProblem(file, 0, 0, module, path, message)
				: new ConfigProblem(file, position[0], position[1], module, path, message);
	}

	/** The file and position, for example {@code config/sphinx-kit/sphinx-kit.toml · line 18, column 9}. */
	public String where() {
		return line > 0 ? file + " · line " + line + ", column " + column : file;
	}

	/** For example {@code Locksmith · locksmith.default_spawn_radius must be a whole number of at least 0.} */
	public String detail() {
		return (module == null ? "" : module + " · ") + (path == null ? "" : TomlFiles.path(path) + " ") + message + ".";
	}

	@Override
	public String toString() {
		return where() + ": " + detail();
	}
}
