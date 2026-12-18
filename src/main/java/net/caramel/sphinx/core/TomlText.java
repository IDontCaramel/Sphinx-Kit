package net.caramel.sphinx.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Finds where tables and keys are written in TOML text, and changes single keys in place so comments, blank
 * lines and the operator's layout survive. It understands the layouts Sphinx Kit writes and common hand edits.
 * For anything else, such as arrays of tables, {@link #locate} gives no position and {@link #apply} refuses.
 */
public final class TomlText {
	private TomlText() {
	}

	/**
	 * A {@code [table]} header or a {@code key = value} statement. Lines and columns count from 1; offsets
	 * index the text. {@code start} is where the statement's first line begins, {@code end} is past the
	 * newline that ends its last line.
	 */
	record Statement(boolean header, List<String> table, List<String> key, int line, int column,
			int valueLine, int valueColumn, int valueStart, int valueEnd, int start, int end) {
		List<String> path() {
			return Stream.concat(table.stream(), key.stream()).toList();
		}
	}

	/** Thrown when the text uses a layout this class does not follow. */
	static final class LayoutException extends Exception {
		LayoutException(String message) {
			super(message);
		}
	}

	/**
	 * Line and column where the value at {@code path} is written, or its table header. When the path itself is
	 * not written on its own line, as inside an inline table, gives the nearest parent that is. Null when the
	 * position is not certain.
	 */
	public static int[] locate(String text, List<String> path) {
		if (path == null) return null;
		List<Statement> statements;
		try {
			statements = scan(text);
		} catch (LayoutException e) {
			return null;
		}
		for (int n = path.size(); n > 0; n--) {
			List<String> prefix = path.subList(0, n);
			List<Statement> found = statements.stream()
					.filter(s -> s.header() ? s.table().equals(prefix) : s.path().equals(prefix)).toList();
			if (found.size() > 1) return null;
			if (found.size() == 1) {
				Statement s = found.getFirst();
				return s.header() ? new int[] {s.line(), s.column()} : new int[] {s.valueLine(), s.valueColumn()};
			}
		}
		return null;
	}

	/**
	 * Applies {@code edits} to the text and checks that the result parses to exactly the expected settings,
	 * with everything else unchanged. Throws without a partial result when it cannot do that safely.
	 */
	public static String apply(String text, List<TomlEdit> edits) throws IOException {
		ObjectNode expected = TomlFiles.parse(text).deepCopy();
		String result = text;
		try {
			for (TomlEdit edit : edits) {
				expect(expected, edit);
				result = switch (edit) {
					case TomlEdit.Put put -> put(result, put.table(), put.key(), TomlFiles.literal(put.value()));
					case TomlEdit.Remove remove -> remove(result, remove.table(), remove.key());
					case TomlEdit.DropEmptyTable drop -> dropEmptyTable(result, drop.table());
				};
			}
		} catch (LayoutException e) {
			throw new IOException("the file's layout around this setting cannot be changed safely; edit it by hand: " + e.getMessage());
		}
		ObjectNode actual;
		try {
			actual = TomlFiles.parse(result);
		} catch (TomlFiles.SyntaxException e) {
			throw new IOException("the change could not be written safely; edit the file by hand");
		}
		if (!pruned(actual).equals(pruned(expected))) {
			throw new IOException("the change could not be written without touching other settings; edit the file by hand");
		}
		return result;
	}

	private static void expect(ObjectNode root, TomlEdit edit) {
		switch (edit) {
			case TomlEdit.Put put -> {
				ObjectNode table = root;
				for (String key : put.table()) {
					JsonNode child = table.get(key);
					table = child instanceof ObjectNode object ? object : table.putObject(key);
				}
				table.set(put.key(), TomlFiles.valueNode(put.value()));
			}
			case TomlEdit.Remove remove -> {
				if (find(root, remove.table()) instanceof ObjectNode table) table.remove(remove.key());
			}
			case TomlEdit.DropEmptyTable drop -> {
				JsonNode parent = find(root, drop.table().subList(0, drop.table().size() - 1));
				if (parent instanceof ObjectNode object && object.get(drop.table().getLast()) instanceof ObjectNode table && table.isEmpty()) {
					object.remove(drop.table().getLast());
				}
			}
		}
	}

	private static JsonNode find(JsonNode root, List<String> path) {
		JsonNode node = root;
		for (String key : path) node = node.path(key);
		return node;
	}

	/** Empty tables carry no settings, so a removed header and an empty table compare equal. */
	private static JsonNode pruned(JsonNode node) {
		if (!node.isObject()) return node;
		ObjectNode copy = ((ObjectNode) node).objectNode();
		for (Iterator<java.util.Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
			var entry = it.next();
			JsonNode value = pruned(entry.getValue());
			if (value.isObject() && value.isEmpty()) continue;
			copy.set(entry.getKey(), value);
		}
		return copy;
	}

	private static String put(String text, List<String> table, String key, String literal) throws LayoutException {
		List<Statement> statements = scan(text);
		List<String> path = SettingsException.append(table, key);
		List<Statement> direct = statements.stream()
				.filter(s -> !s.header() && s.table().equals(table) && s.key().equals(List.of(key))).toList();
		if (direct.size() == 1) {
			Statement s = direct.getFirst();
			return text.substring(0, s.valueStart()) + literal + text.substring(s.valueEnd());
		}
		requireNotWrittenElsewhere(statements, path);
		String newline = newline(text);
		String entry = TomlFiles.key(key) + " = " + literal + newline;
		List<Statement> headers = statements.stream().filter(s -> s.header() && s.table().equals(table)).toList();
		if (headers.size() > 1) throw new LayoutException("[" + TomlFiles.path(table) + "] appears more than once");
		if (headers.size() == 1) return insert(text, sectionEnd(statements, headers.getFirst()), entry, newline);
		// A new table goes after the module's last table, or at the end of the file.
		Statement last = null;
		for (Statement s : statements) {
			if (s.header() && !s.table().isEmpty() && s.table().getFirst().equals(table.getFirst())) last = s;
		}
		int at = last == null ? text.length() : sectionEnd(statements, last);
		String block = "[" + TomlFiles.path(table) + "]" + newline + entry;
		return insert(text, at, at == 0 ? block : newline + block, newline);
	}

	private static String remove(String text, List<String> table, String key) throws LayoutException {
		List<Statement> statements = scan(text);
		List<Statement> direct = statements.stream()
				.filter(s -> !s.header() && s.table().equals(table) && s.key().equals(List.of(key))).toList();
		if (direct.size() == 1) {
			Statement s = direct.getFirst();
			return text.substring(0, s.start()) + text.substring(s.end());
		}
		requireNotWrittenElsewhere(statements, SettingsException.append(table, key));
		return text;
	}

	private static String dropEmptyTable(String text, List<String> table) throws LayoutException {
		List<Statement> statements = scan(text);
		List<Statement> headers = statements.stream().filter(s -> s.header() && s.table().equals(table)).toList();
		if (headers.size() != 1) return text;
		Statement header = headers.getFirst();
		boolean used = statements.stream().anyMatch(s -> s != header && startsWith(s.header() ? s.table() : s.path(), table));
		if (used) return text;
		int start = header.start();
		// Take the blank line that separated the table from the one before, so no double gap is left behind.
		int before = previousLineStart(text, start);
		if (before >= 0 && text.substring(before, start).isBlank() && (header.end() >= text.length() || isBlankLineAt(text, header.end()))) {
			start = before;
		}
		return text.substring(0, start) + text.substring(header.end());
	}

	private static void requireNotWrittenElsewhere(List<Statement> statements, List<String> path) throws LayoutException {
		for (Statement s : statements) {
			List<String> written = s.header() ? s.table() : s.path();
			if (startsWith(written, path) || (!s.header() && startsWith(path, written))) {
				throw new LayoutException(TomlFiles.path(path) + " is written in a form that cannot be edited in place");
			}
		}
	}

	private static boolean startsWith(List<String> path, List<String> prefix) {
		return path.size() >= prefix.size() && path.subList(0, prefix.size()).equals(prefix);
	}

	/** Where the section that {@code from} is in ends: past its last statement before the next header. */
	private static int sectionEnd(List<Statement> statements, Statement from) {
		int end = from.end();
		for (int i = statements.indexOf(from) + 1; i < statements.size() && !statements.get(i).header(); i++) {
			end = statements.get(i).end();
		}
		return end;
	}

	private static String insert(String text, int at, String block, String newline) {
		String before = text.substring(0, at);
		if (!before.isEmpty() && !before.endsWith("\n")) before += newline;
		return before + block + text.substring(at);
	}

	private static String newline(String text) {
		return text.contains("\r\n") ? "\r\n" : "\n";
	}

	private static int previousLineStart(String text, int lineStart) {
		if (lineStart == 0) return -1;
		int i = lineStart - 1;
		if (i > 0 && text.charAt(i) == '\n' && text.charAt(i - 1) == '\r') i--;
		while (i > 0 && text.charAt(i - 1) != '\n') i--;
		return i;
	}

	private static boolean isBlankLineAt(String text, int lineStart) {
		int end = text.indexOf('\n', lineStart);
		return text.substring(lineStart, end < 0 ? text.length() : end).isBlank();
	}

	static List<Statement> scan(String text) throws LayoutException {
		Scanner s = new Scanner(text);
		List<Statement> statements = new ArrayList<>();
		List<String> table = List.of();
		while (true) {
			s.skipBlank();
			if (s.atEnd()) break;
			char c = s.peek();
			if (c == '\n' || c == '\r') {
				s.newline();
				continue;
			}
			if (c == '#') {
				s.skipComment();
				continue;
			}
			int line = s.line;
			int column = s.column();
			int start = s.lineStart;
			if (c == '[') {
				if (s.startsWith("[[")) throw new LayoutException("arrays of tables are not supported");
				s.pos++;
				table = s.key();
				s.expect(']');
				s.endOfLine();
				statements.add(new Statement(true, table, List.of(), line, column, line, column, -1, -1, start, s.pos));
				continue;
			}
			List<String> key = s.key();
			s.expect('=');
			s.skipBlank();
			int valueLine = s.line;
			int valueColumn = s.column();
			int valueStart = s.pos;
			int valueEnd = s.value();
			s.endOfLine();
			statements.add(new Statement(false, table, key, line, column, valueLine, valueColumn, valueStart, valueEnd, start, s.pos));
		}
		return statements;
	}

	private static final class Scanner {
		private final String text;
		private int pos;
		private int line = 1;
		private int lineStart;

		Scanner(String text) {
			this.text = text;
		}

		boolean atEnd() {
			return pos >= text.length();
		}

		char peek() {
			return text.charAt(pos);
		}

		boolean startsWith(String prefix) {
			return text.startsWith(prefix, pos);
		}

		int column() {
			return pos - lineStart + 1;
		}

		void skipBlank() {
			while (!atEnd() && (peek() == ' ' || peek() == '\t')) pos++;
		}

		void skipComment() {
			while (!atEnd() && peek() != '\n' && peek() != '\r') pos++;
		}

		void newline() {
			if (peek() == '\r' && pos + 1 < text.length() && text.charAt(pos + 1) == '\n') pos++;
			pos++;
			line++;
			lineStart = pos;
		}

		void expect(char c) throws LayoutException {
			skipBlank();
			if (atEnd() || peek() != c) throw new LayoutException("expected " + c + " on line " + line);
			pos++;
		}

		/** Allows trailing blanks and a comment, then consumes the newline. */
		void endOfLine() throws LayoutException {
			skipBlank();
			if (!atEnd() && peek() == '#') skipComment();
			if (atEnd()) return;
			if (peek() != '\n' && peek() != '\r') throw new LayoutException("unexpected text on line " + line);
			newline();
		}

		List<String> key() throws LayoutException {
			List<String> keys = new ArrayList<>();
			while (true) {
				skipBlank();
				if (atEnd()) throw new LayoutException("missing key on line " + line);
				char c = peek();
				if (c == '"') {
					if (startsWith("\"\"\"")) throw new LayoutException("multi-line key on line " + line);
					keys.add(basicString());
				} else if (c == '\'') {
					if (startsWith("'''")) throw new LayoutException("multi-line key on line " + line);
					keys.add(literalString());
				} else {
					int from = pos;
					while (!atEnd() && isBare(peek())) pos++;
					if (from == pos) throw new LayoutException("missing key on line " + line);
					keys.add(text.substring(from, pos));
				}
				skipBlank();
				if (atEnd() || peek() != '.') return keys;
				pos++;
			}
		}

		private static boolean isBare(char c) {
			return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_' || c == '-';
		}

		private String basicString() throws LayoutException {
			pos++;
			StringBuilder out = new StringBuilder();
			while (true) {
				if (atEnd() || peek() == '\n' || peek() == '\r') throw new LayoutException("unclosed string on line " + line);
				char c = text.charAt(pos++);
				if (c == '"') return out.toString();
				if (c != '\\') {
					out.append(c);
					continue;
				}
				if (atEnd()) throw new LayoutException("unclosed string on line " + line);
				char e = text.charAt(pos++);
				switch (e) {
					case 'b' -> out.append('\b');
					case 't' -> out.append('\t');
					case 'n' -> out.append('\n');
					case 'f' -> out.append('\f');
					case 'r' -> out.append('\r');
					case 'e' -> out.append('\u001b');
					case '"' -> out.append('"');
					case '\\' -> out.append('\\');
					case 'u', 'U' -> {
						int digits = e == 'u' ? 4 : 8;
						if (pos + digits > text.length()) throw new LayoutException("bad escape on line " + line);
						try {
							out.appendCodePoint(Integer.parseInt(text.substring(pos, pos + digits), 16));
						} catch (IllegalArgumentException ex) {
							throw new LayoutException("bad escape on line " + line);
						}
						pos += digits;
					}
					default -> throw new LayoutException("bad escape on line " + line);
				}
			}
		}

		private String literalString() throws LayoutException {
			int from = ++pos;
			while (!atEnd() && peek() != '\'') {
				if (peek() == '\n' || peek() == '\r') throw new LayoutException("unclosed string on line " + line);
				pos++;
			}
			if (atEnd()) throw new LayoutException("unclosed string on line " + line);
			return text.substring(from, pos++);
		}

		/** Skips one value, across lines for arrays and multi-line strings. Returns where its text ends. */
		int value() throws LayoutException {
			int start = pos;
			int depth = 0;
			int end = pos;
			while (!atEnd()) {
				char c = peek();
				if (c == '"' || c == '\'') {
					skipString(c);
					end = pos;
					continue;
				}
				if (c == '#') {
					if (depth == 0) break;
					skipComment();
					continue;
				}
				if (c == '\n' || c == '\r') {
					if (depth == 0) break;
					newline();
					continue;
				}
				if (c == '[' || c == '{') depth++;
				if ((c == ']' || c == '}') && --depth < 0) throw new LayoutException("unbalanced brackets on line " + line);
				pos++;
				if (c != ' ' && c != '\t') end = pos;
			}
			if (depth != 0) throw new LayoutException("unclosed value on line " + line);
			if (end == start) throw new LayoutException("missing value on line " + line);
			return end;
		}

		private void skipString(char quote) throws LayoutException {
			String triple = String.valueOf(quote).repeat(3);
			if (!startsWith(triple)) {
				if (quote == '"') basicString();
				else literalString();
				return;
			}
			pos += 3;
			while (true) {
				if (atEnd()) throw new LayoutException("unclosed multi-line string");
				char c = peek();
				if (quote == '"' && c == '\\') {
					pos++;
					if (!atEnd() && (peek() == '\n' || peek() == '\r')) newline();
					else pos++;
					continue;
				}
				if (c == '\n' || c == '\r') {
					newline();
					continue;
				}
				if (startsWith(triple)) {
					pos += 3;
					// Up to two more quotes may end the string itself, as in """a""""".
					for (int extra = 0; extra < 2 && !atEnd() && peek() == quote; extra++) pos++;
					return;
				}
				pos++;
			}
		}
	}
}
