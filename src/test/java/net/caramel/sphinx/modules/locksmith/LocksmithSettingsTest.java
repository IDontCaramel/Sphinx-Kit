package net.caramel.sphinx.modules.locksmith;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LocksmithSettingsTest {
	@TempDir
	Path dir;

	@Test
	void readsSpawnRadius() throws IOException {
		Path file = dir.resolve("locksmith.toml");
		Files.writeString(file, "[shops]\ndefault_spawn_radius = 32\n");
		assertEquals(32, LocksmithModule.readSettings(file));
		Files.writeString(file, "");
		assertEquals(100, LocksmithModule.readSettings(file));
	}

	@Test
	void rejectsInvalidSettings() throws IOException {
		Path file = dir.resolve("locksmith.toml");
		for (String text : List.of("[shops]\ndefault_spawn_radius = -1\n", "[shops]\ndefault_spawn_radius = 1.5\n",
				"[shops]\nradius = 1\n", "[shop]\n", "[shops]\ndefault_spawn_radius = \"10\"\n", "shops = false\n")) {
			Files.writeString(file, text);
			assertThrows(IOException.class, () -> LocksmithModule.readSettings(file), text);
		}
	}
}
