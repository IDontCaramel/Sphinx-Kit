package net.caramel.sphinx.core;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.toml.TomlMapper;

import java.io.IOException;

/** Parses TOML settings with errors short enough for a chat line. */
public final class TomlFiles {
	private static final TomlMapper MAPPER = new TomlMapper();

	private TomlFiles() {
	}

	public static JsonNode parse(String text) throws IOException {
		try {
			return MAPPER.readTree(text);
		} catch (JsonProcessingException e) {
			JsonLocation at = e.getLocation();
			String where = at == null ? "" : "line " + at.getLineNr() + ", column " + at.getColumnNr() + ": ";
			throw new IOException(where + e.getOriginalMessage(), e);
		}
	}
}
