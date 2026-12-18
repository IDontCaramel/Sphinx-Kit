package net.caramel.sk.modules.density.config;

import net.caramel.sk.core.TestModules;
import net.caramel.sk.core.TomlEdit;
import net.caramel.sk.core.TomlText;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DensitySettingsTest {
	private static final Identifier DIAMOND = Identifier.parse("minecraft:diamond_ore");
	private static final Identifier DEEPSLATE = Identifier.parse("minecraft:deepslate_diamond_ore");

	@Test
	void readsMultipliersAndDropsOnes() {
		OreDensityConfig config = (OreDensityConfig) TestModules.section("density",
				"[density.ores]\n\"minecraft:diamond_ore\" = 0.5\ndeepslate_diamond_ore = 0\n\"minecraft:coal_ore\" = 1\n").settings();
		assertEquals(Map.of(DIAMOND, 0.5, DEEPSLATE, 0.0), config.overrides());
	}

	@Test
	void reportsEveryBadEntryByPath() {
		assertEquals(List.of(
				"config/sphinx-kit/sphinx-kit.toml · line 2, column 15: are-you-dense (ayd) · density.ores.\"Not An Id\" is not a valid block ID.",
				"config/sphinx-kit/sphinx-kit.toml · line 3, column 27: are-you-dense (ayd) · density.ores.\"minecraft:diamond_ore\" must be a number from 0 to 10.",
				"config/sphinx-kit/sphinx-kit.toml · line 4, column 37: are-you-dense (ayd) · density.ores.\"minecraft:deepslate_diamond_ore\" must be a number from 0 to 10."),
				TestModules.problems("density", "[density.ores]\n\"Not An Id\" = 1\n\"minecraft:diamond_ore\" = \"x\"\n\"minecraft:deepslate_diamond_ore\" = 11\n"));
		assertEquals(List.of("config/sphinx-kit/sphinx-kit.toml · line 2, column 8: are-you-dense (ayd) · density.ores must be a table."),
				TestModules.problems("density", "[density]\nores = 5\n"));
	}

	@Test
	void editsKeepTheOperatorsSpellingAndComments() throws Exception {
		String text = "[density]\nenabled = true\n\n[density.ores]\n# halved\ndiamond_ore = 0.5\n\"minecraft:coal_ore\" = 2.0\n";
		var section = TestModules.section("density", text);
		OreDensityConfig current = (OreDensityConfig) section.settings();
		OreDensityConfig next = current.withFamily(List.of(DIAMOND, DEEPSLATE), 0.25).withoutFamily(List.of(Identifier.parse("minecraft:coal_ore")));
		List<TomlEdit> edits = DensitySettings.edits(section.raw(), next);
		assertEquals("[density]\nenabled = true\n\n[density.ores]\n# halved\ndiamond_ore = 0.25\n\"minecraft:deepslate_diamond_ore\" = 0.25\n",
				TomlText.apply(text, edits));
	}
}
