package net.caramel.sk.modules.towns;

import net.caramel.sk.core.TestModules;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TownsSettingsTest {
	@Test
	void readsPlayerCounts() {
		assertEquals(new TownsSettings(3, 10), TestModules.section("towns", "[towns]\nenabled = true\n").settings());
		assertEquals(new TownsSettings(3, 10), TestModules.section("towns", "[density]\n").settings());
		assertEquals(new TownsSettings(1, 1), TestModules.section("towns", "[towns]\nmin_players = 1\nmax_players = 1\n").settings());
		assertEquals(new TownsSettings(5, 20), TestModules.section("towns", "[towns]\nmin_players = 5\nmax_players = 20\n").settings());
	}

	@Test
	void rejectsInvalidSettingsByPath() {
		for (String value : List.of("0", "-1", "2.5", "\"3\"", "99999999999")) {
			assertEquals(List.of("config/sphinx-kit/sphinx-kit.toml · line 2, column 15: Towns · towns.min_players must be a whole number of at least 1."),
					TestModules.problems("towns", "[towns]\nmin_players = " + value + "\n"), value);
			assertEquals(List.of("config/sphinx-kit/sphinx-kit.toml · line 2, column 15: Towns · towns.max_players must be a whole number of at least 1."),
					TestModules.problems("towns", "[towns]\nmax_players = " + value + "\n"), value);
		}
		assertEquals(List.of("config/sphinx-kit/sphinx-kit.toml · line 2, column 8: Towns · towns.size is not a known setting."),
				TestModules.problems("towns", "[towns]\nsize = 1\n"));
	}

	@Test
	void rejectsAMaximumBelowTheMinimum() {
		assertEquals(List.of("config/sphinx-kit/sphinx-kit.toml · line 3, column 15: Towns · towns.max_players must be at least min_players."),
				TestModules.problems("towns", "[towns]\nmin_players = 5\nmax_players = 4\n"));
		List<String> belowDefault = TestModules.problems("towns", "[towns]\nmin_players = 11\n");
		assertEquals(1, belowDefault.size());
		assertEquals("Towns · towns.max_players must be at least min_players.", belowDefault.getFirst().replaceFirst("^.*?: ", ""));
	}
}
