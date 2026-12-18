package net.caramel.sk.modules.locksmith;

import net.caramel.sk.core.TestModules;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LocksmithSettingsTest {
	@Test
	void readsSpawnRadius() {
		assertEquals(new LocksmithSettings(32), TestModules.section("locksmith", "[locksmith]\ndefault_spawn_radius = 32\n").settings());
		assertEquals(new LocksmithSettings(100), TestModules.section("locksmith", "[locksmith]\nenabled = false\n").settings());
		assertEquals(new LocksmithSettings(100), TestModules.section("locksmith", "[density]\n").settings());
	}

	@Test
	void rejectsInvalidSettingsByPathWithoutTheValue() {
		for (String value : List.of("-1", "1.5", "\"10\"", "false", "99999999999")) {
			assertEquals(List.of("config/sphinx-kit/sphinx-kit.toml · line 2, column 24: Locksmith · locksmith.default_spawn_radius must be a whole number of at least 0."),
					TestModules.problems("locksmith", "[locksmith]\ndefault_spawn_radius = " + value + "\n"), value);
		}
		assertEquals(List.of("config/sphinx-kit/sphinx-kit.toml · line 2, column 10: Locksmith · locksmith.radius is not a known setting."),
				TestModules.problems("locksmith", "[locksmith]\nradius = 1\n"));
	}

	@Test
	void readsTheSplitFileOnlyForImports() throws Exception {
		var legacy = LocksmithSettings.FORMAT.legacy().getFirst();
		assertEquals("sphinx-kit/locksmith.toml", legacy.file());
		assertEquals(new LocksmithSettings(7), legacy.parse().parse(net.caramel.sk.core.SettingsTable.of(List.of(),
				net.caramel.sk.core.TomlFiles.parse("[shops]\ndefault_spawn_radius = 7\n"))));
	}
}
