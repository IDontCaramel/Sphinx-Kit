package net.caramel.sk.modules.totem;

import net.caramel.sk.core.TestModules;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TotemSettingsTest {
	@Test
	void readsTheCooldown() {
		assertEquals(new TotemSettings(30), TestModules.section("totem", "[totem]\nenabled = true\n").settings());
		assertEquals(new TotemSettings(30), TestModules.section("totem", "[density]\n").settings());
		assertEquals(new TotemSettings(0), TestModules.section("totem", "[totem]\ncooldown_seconds = 0\n").settings());
		assertEquals(new TotemSettings(Integer.MAX_VALUE), TestModules.section("totem", "[totem]\ncooldown_seconds = 2147483647\n").settings());
	}

	@Test
	void rejectsInvalidCooldowns() {
		for (String value : List.of("-1", "2.5", "\"30\"", "99999999999")) {
			assertEquals(List.of("config/sphinx-kit/sphinx-kit.toml · line 2, column 20: Totem · totem.cooldown_seconds must be a whole number of at least 0."),
					TestModules.problems("totem", "[totem]\ncooldown_seconds = " + value + "\n"), value);
		}
		assertEquals(List.of("config/sphinx-kit/sphinx-kit.toml · line 2, column 9: Totem · totem.extra is not a known setting."),
				TestModules.problems("totem", "[totem]\nextra = 1\n"));
	}
}
