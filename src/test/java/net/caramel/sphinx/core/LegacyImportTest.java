package net.caramel.sphinx.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyImportTest {
	@TempDir
	Path dir;

	@Test
	void copiesOnceAndKeepsBothFiles() throws Exception {
		Path legacy = dir.resolve("are-you-dense.toml");
		Path destination = dir.resolve("sphinx/density.toml");
		Files.writeString(legacy, "[ores]\n\"minecraft:diamond_ore\" = 0.5\n");

		assertTrue(LegacyImport.copyIfAbsent(legacy, destination, LoggerFactory.getLogger("test")));
		assertEquals(Files.readString(legacy), Files.readString(destination));

		Files.writeString(destination, "[ores]\n\"minecraft:diamond_ore\" = 2.0\n");
		assertFalse(LegacyImport.copyIfAbsent(legacy, destination, LoggerFactory.getLogger("test")));
		assertEquals("[ores]\n\"minecraft:diamond_ore\" = 2.0\n", Files.readString(destination));
		assertEquals("[ores]\n\"minecraft:diamond_ore\" = 0.5\n", Files.readString(legacy));
	}

	@Test
	void missingLegacyFileImportsNothing() throws Exception {
		assertFalse(LegacyImport.copyIfAbsent(dir.resolve("none.toml"), dir.resolve("out.toml"), LoggerFactory.getLogger("test")));
		assertFalse(Files.exists(dir.resolve("out.toml")));
	}
}
