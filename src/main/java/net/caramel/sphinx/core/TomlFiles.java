package net.caramel.sphinx.core;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.toml.TomlMapper;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Parses and writes TOML settings. */
public final class TomlFiles {
	private static final TomlMapper MAPPER = new TomlMapper();

	private TomlFiles() {
	}

	/**
	 * TOML that does not parse. It carries only the parser's position: the parser's own message can quote
	 * the text, which may hold a token.
	 */
	public static final class SyntaxException extends IOException {
		private final int line;
		private final int column;

		SyntaxException(int line, int column, Throwable cause) {
			super(line > 0 ? "line " + line + ", column " + column + ": invalid TOML" : "invalid TOML", cause);
			this.line = line;
			this.column = column;
		}

		/** 1-based, or 0 when the parser gave no position. */
		public int line() {
			return line;
		}

		public int column() {
			return column;
		}
	}

	public static ObjectNode parse(String text) throws SyntaxException {
		JsonNode root;
		try {
			root = MAPPER.readTree(text);
		} catch (JsonProcessingException e) {
			JsonLocation at = e.getLocation();
			throw at == null ? new SyntaxException(0, 0, null) : new SyntaxException(at.getLineNr(), at.getColumnNr(), null);
		}
		if (root == null || root.isMissingNode()) return JsonNodeFactory.instance.objectNode();
		return (ObjectNode) root;
	}

	/** A key as TOML writes it: bare when it can be, otherwise quoted. */
	public static String key(String key) {
		return key.matches("[A-Za-z0-9_-]+") ? key : quote(key);
	}

	/** A setting path such as {@code item-manager.items."minecraft:elytra".limit}. */
	public static String path(List<String> keys) {
		return keys.stream().map(TomlFiles::key).collect(Collectors.joining("."));
	}

	/** A TOML value for a boolean, whole number, finite double, string or list of those. */
	public static String literal(Object value) {
		return switch (value) {
			case Boolean b -> b.toString();
			case Integer i -> i.toString();
			case Long l -> l.toString();
			case Double d -> {
				if (!Double.isFinite(d)) throw new IllegalArgumentException("not a finite number");
				yield d.toString();
			}
			case String s -> s.contains("\n") ? multiline(s) : quote(s);
			case List<?> list -> list.stream().map(TomlFiles::literal).collect(Collectors.joining(", ", "[", "]"));
			default -> throw new IllegalArgumentException("cannot write " + value.getClass().getSimpleName());
		};
	}

	/** The value {@link #literal} writes, as the parser reads it back. */
	static JsonNode valueNode(Object value) {
		try {
			return parse("v = " + literal(value) + "\n").get("v");
		} catch (SyntaxException e) {
			throw new IllegalStateException("written value does not parse", e);
		}
	}

	private static String quote(String text) {
		return '"' + escape(text, false) + '"';
	}

	private static String multiline(String text) {
		// The newline after the opening quotes is not part of the string.
		return "\"\"\"\n" + escape(text, true) + "\"\"\"";
	}

	private static String escape(String text, boolean keepNewlines) {
		StringBuilder out = new StringBuilder(text.length() + 8);
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			switch (c) {
				case '"' -> out.append("\\\"");
				case '\\' -> out.append("\\\\");
				case '\n' -> out.append(keepNewlines ? "\n" : "\\n");
				case '\t' -> out.append("\\t");
				case '\r' -> out.append("\\r");
				case '\b' -> out.append("\\b");
				case '\f' -> out.append("\\f");
				default -> {
					if (c < 0x20 || c == 0x7f) out.append(String.format("\\u%04X", (int) c));
					else out.append(c);
				}
			}
		}
		return out.toString();
	}

	/** A table to write: keys first, then subtables under their own headers. */
	public static final class Table {
		private final Map<String, Object> values = new LinkedHashMap<>();
		private final Map<String, Table> tables = new LinkedHashMap<>();

		public Table put(String key, Object value) {
			values.put(key, value);
			return this;
		}

		public Table table(String key) {
			return tables.computeIfAbsent(key, k -> new Table());
		}
	}

	/** Writes every table under {@code root} with a header, keeping the order the tables were added in. */
	public static String render(Table root) {
		StringBuilder out = new StringBuilder();
		root.tables.forEach((key, table) -> render(out, List.of(key), table));
		return out.toString();
	}

	private static void render(StringBuilder out, List<String> path, Table table) {
		// A table with only subtables needs no header of its own; an empty one keeps its header to show where entries go.
		if (!table.values.isEmpty() || table.tables.isEmpty()) {
			if (!out.isEmpty()) out.append('\n');
			out.append('[').append(path(path)).append("]\n");
			table.values.forEach((key, value) -> out.append(key(key)).append(" = ").append(literal(value)).append('\n'));
		}
		table.tables.forEach((key, child) -> render(out, SettingsException.append(path, key), child));
	}
}
