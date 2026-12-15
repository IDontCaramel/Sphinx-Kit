package net.caramel.sphinx.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SphinxConfigTest {
	private static final List<String> IDS = List.of("locksmith", "sentinel", "density");

	@TempDir
	Path dir;

	@Test
	void writesDefaultFileWithEveryModuleOn() throws IOException {
		Path file = dir.resolve("sphinx/sphinx.toml");
		assertEquals(Map.of("locksmith", true, "sentinel", true, "density", true), SphinxConfig.load(file, IDS));
		assertTrue(Files.readString(file).contains("density = true"));
	}

	@Test
	void keepsEditsOnLaterLoads() throws IOException {
		Path file = dir.resolve("sphinx.toml");
		SphinxConfig.load(file, IDS);
		Files.writeString(file, Files.readString(file).replace("sentinel = true", "sentinel = false"));
		assertEquals(false, SphinxConfig.load(file, IDS).get("sentinel"));
		assertEquals(false, SphinxConfig.load(file, IDS).get("sentinel"));
	}

	@Test
	void missingSwitchesDefaultToOn() throws IOException {
		assertEquals(Map.of("locksmith", false, "sentinel", true, "density", true),
				SphinxConfig.parse("[modules]\nlocksmith = false\n", IDS));
	}

	@Test
	void rejectsUnknownModulesSectionsAndValues() {
		for (String text : List.of("[modules]\nshops = true\n", "[module]\nlocksmith = true\n",
				"[modules]\nlocksmith = \"yes\"\n", "[modules\nlocksmith = true\n")) {
			assertThrows(IOException.class, () -> SphinxConfig.parse(text, IDS), text);
		}
	}
}
