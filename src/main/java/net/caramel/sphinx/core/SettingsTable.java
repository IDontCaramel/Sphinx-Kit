package net.caramel.sphinx.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One TOML table as a module reads it, with helpers that report problems by setting path. */
public final class SettingsTable {
	private final List<String> path;
	private final JsonNode node;

	private SettingsTable(List<String> path, JsonNode node) {
		this.path = List.copyOf(path);
		this.node = node;
	}

	public static SettingsTable of(List<String> path, JsonNode node) {
		return new SettingsTable(path, node == null || node.isMissingNode() ? JsonNodeFactory.instance.objectNode() : node);
	}

	public List<String> path() {
		return path;
	}

	public List<String> path(String key) {
		return SettingsException.append(path, key);
	}

	public JsonNode raw() {
		return node;
	}

	public boolean has(String key) {
		return node.has(key);
	}

	public SettingsException problem(String key, String message) {
		return new SettingsException(path(key), message);
	}

	public void allowOnly(Set<String> keys) throws SettingsException {
		List<SettingsException.Issue> unknown = new ArrayList<>();
		for (Iterator<String> names = node.fieldNames(); names.hasNext(); ) {
			String name = names.next();
			if (!keys.contains(name)) unknown.add(new SettingsException.Issue(path(name), "is not a known setting"));
		}
		if (!unknown.isEmpty()) throw new SettingsException(unknown);
	}

	/** The named table, or an empty one when it is absent. */
	public SettingsTable table(String key) throws SettingsException {
		JsonNode child = node.path(key);
		if (child.isMissingNode()) return of(path(key), null);
		if (!child.isObject()) throw problem(key, "must be a table");
		return new SettingsTable(path(key), child);
	}

	public boolean bool(String key, boolean fallback) throws SettingsException {
		JsonNode value = node.path(key);
		if (value.isMissingNode()) return fallback;
		if (!value.isBoolean()) throw problem(key, "must be true or false");
		return value.booleanValue();
	}

	/** A whole number in {@code min..max}. {@code requirement} describes the accepted values, for example "must be at least 0". */
	public int integer(String key, int fallback, int min, int max, String requirement) throws SettingsException {
		JsonNode value = node.path(key);
		if (value.isMissingNode()) return fallback;
		if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < min || value.intValue() > max) {
			throw problem(key, requirement);
		}
		return value.intValue();
	}

	public Iterable<Map.Entry<String, JsonNode>> entries() {
		return node::fields;
	}
}
