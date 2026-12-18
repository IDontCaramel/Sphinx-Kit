package net.caramel.sphinx.core;

import java.util.List;
import java.util.stream.Stream;

/** Settings that cannot be used. Each issue names a setting path and what it must be, never the value found there. */
public final class SettingsException extends Exception {
	public record Issue(List<String> path, String message) {
		public Issue {
			path = List.copyOf(path);
		}

		@Override
		public String toString() {
			return TomlFiles.path(path) + " " + message;
		}
	}

	private final List<Issue> issues;

	public SettingsException(List<String> path, String message) {
		this(List.of(new Issue(path, message)));
	}

	public SettingsException(List<Issue> issues) {
		super(issues.getFirst().toString());
		this.issues = List.copyOf(issues);
	}

	public List<Issue> issues() {
		return issues;
	}

	static List<String> append(List<String> path, String key) {
		return Stream.concat(path.stream(), Stream.of(key)).toList();
	}
}
