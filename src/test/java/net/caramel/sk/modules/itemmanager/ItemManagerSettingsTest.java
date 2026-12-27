package net.caramel.sk.modules.itemmanager;

import net.caramel.sk.core.TestModules;
import net.caramel.sk.core.TomlText;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemManagerSettingsTest {
	private static final Identifier DIAMOND = Identifier.parse("minecraft:diamond");
	private static final Identifier SWORD = Identifier.parse("minecraft:diamond_sword");
	private static final String EXAMPLE = """
			[item-manager]
			enabled = true
			count_bundle_contents = true
			count_shulker_contents = false

			[item-manager.items."minecraft:diamond"]
			rate = 2.0
			limit = 16

			[item-manager.items."minecraft:diamond_sword"]
			enchant = false
			""";

	private static ItemManagerSettings parse(String text) {
		return (ItemManagerSettings) TestModules.section("item-manager", text).settings();
	}

	@Test
	void documentedExampleReads() {
		ItemManagerSettings parsed = parse(EXAMPLE);
		assertTrue(parsed.countBundles());
		assertFalse(parsed.countShulkers());
		assertEquals(new ItemRule(2.0, 1.0, OptionalInt.of(16), true), parsed.rule(DIAMOND));
		assertEquals(new ItemRule(1.0, 1.0, OptionalInt.empty(), false), parsed.rule(SWORD));
		assertEquals(ItemManagerSettings.DEFAULT, parse("[locksmith]\n"));
	}

	@Test
	void rejectsInvalidRulesByPathWithoutTheValue() {
		assertEquals(List.of(
				"config/sphinx-kit/sphinx-kit.toml · line 3, column 1: Item Manager · item-manager.items.\"minecraft:diamond\" names the same item as another rule.",
				"config/sphinx-kit/sphinx-kit.toml · line 7, column 8: Item Manager · item-manager.items.emerald.rate must be a number from 0 to 100.",
				"config/sphinx-kit/sphinx-kit.toml · line 9, column 9: Item Manager · item-manager.items.elytra.limit must be a whole number of at least 0.",
				"config/sphinx-kit/sphinx-kit.toml · line 10, column 1: Item Manager · item-manager.items.\"Bad Id\" is not a valid item ID.",
				"config/sphinx-kit/sphinx-kit.toml · line 12, column 10: Item Manager · item-manager.items.book.colour is not a known setting."),
				TestModules.problems("item-manager", """
						[item-manager.items.diamond]
						rate = 2
						[item-manager.items."minecraft:diamond"]
						rate = 3
						[item-manager.items.emerald]

						rate = -5
						[item-manager.items.elytra]
						limit = 1.5
						[item-manager.items."Bad Id"]
						[item-manager.items.book]
						colour = 1
						"""));
		assertEquals(List.of("config/sphinx-kit/sphinx-kit.toml · line 2, column 25: Item Manager · item-manager.count_bundle_contents must be true or false."),
				TestModules.problems("item-manager", "[item-manager]\ncount_bundle_contents = \"yes\"\n"));
	}

	@Test
	void editsWriteOnlyTheRuleAndRemoveItWhenBackAtDefault() throws Exception {
		var section = TestModules.section("item-manager", EXAMPLE);
		String limited = TomlText.apply(EXAMPLE, ItemManagerSettings.edits(section.raw(), DIAMOND, new ItemRule(2.0, 1.0, OptionalInt.of(4), true)));
		assertEquals(EXAMPLE.replace("limit = 16", "limit = 4"), limited);
		String reset = TomlText.apply(EXAMPLE, ItemManagerSettings.edits(section.raw(), SWORD, ItemRule.DEFAULT));
		assertEquals(EXAMPLE.substring(0, EXAMPLE.indexOf("\n[item-manager.items.\"minecraft:diamond_sword\"]")), reset);
		String added = TomlText.apply(EXAMPLE, ItemManagerSettings.edits(section.raw(), Identifier.parse("minecraft:elytra"),
				new ItemRule(1.0, 1.0, OptionalInt.of(1), true)));
		assertEquals(EXAMPLE + "\n[item-manager.items.\"minecraft:elytra\"]\nlimit = 1\n", added);
	}

	@Test
	void chanceIsSavedAndRead() throws Exception {
		var section = TestModules.section("item-manager", EXAMPLE);
		String text = TomlText.apply(EXAMPLE, ItemManagerSettings.edits(section.raw(), Identifier.parse("minecraft:heavy_core"), ItemRule.DEFAULT.withChance(10)));
		assertEquals(EXAMPLE + "\n[item-manager.items.\"minecraft:heavy_core\"]\nchance_percent = 10.0\n", text);
		assertEquals(10.0, parse(text).rule(Identifier.parse("minecraft:heavy_core")).chancePercent().orElseThrow());
	}

	@Test
	void onePercentAndResetPreserveOtherSettingsAndReplaceLegacyMultipliers() throws Exception {
		String old = "[item-manager.items.diamond]\nrate = 2.0\nchance = 10.0\n";
		var section = TestModules.section("item-manager", old);
		ItemRule legacy = parse(old).rule(DIAMOND);
		assertEquals(10, legacy.legacyChance());
		String changed = TomlText.apply(old, ItemManagerSettings.edits(section.raw(), DIAMOND, legacy.withChance(1)));
		assertEquals(1, parse(changed).rule(DIAMOND).chancePercent().orElseThrow());
		assertFalse(changed.contains("chance ="));
		var current = TestModules.section("item-manager", changed);
		String reset = TomlText.apply(changed, ItemManagerSettings.edits(current.raw(), DIAMOND, parse(changed).rule(DIAMOND).resetChance()));
		assertEquals(ItemRule.DEFAULT.withRate(2), parse(reset).rule(DIAMOND));
	}

	@Test
	void invalidPercentagesAndAmbiguousLegacySettingsAreRejected() {
		for (String value : List.of("-1", "101", "\"50\"", "50\nchance = 2")) {
			assertEquals(1, TestModules.problems("item-manager", "[item-manager.items.diamond]\nchance_percent = " + value + "\n").size());
		}
	}

	@Test
	void protectionIsSavedAndRead() throws Exception {
		String on = TomlText.apply(EXAMPLE, List.of(ItemManagerSettings.protectEdit(ItemCategory.ARMOR, true)));
		assertEquals(EXAMPLE + "\n[item-manager.protect]\narmor = true\n", on);
		assertEquals(Set.of(ItemCategory.ARMOR), parse(on).protectedCategories());
		String off = TomlText.apply(on, List.of(ItemManagerSettings.protectEdit(ItemCategory.ARMOR, false)));
		assertEquals(Set.of(), parse(off).protectedCategories());
		assertEquals(2, TestModules.problems("item-manager", "[item-manager.protect]\narmour = true\ntools = 1\n").size());
	}

	@Test
	void editsUseTheKeyARuleIsWrittenUnder() throws Exception {
		String text = "[item-manager.items.diamond]\nrate = 2\n";
		var section = TestModules.section("item-manager", text);
		assertEquals("[item-manager.items.diamond]\nrate = 3.0\n",
				TomlText.apply(text, ItemManagerSettings.edits(section.raw(), DIAMOND, new ItemRule(3.0, 1.0, OptionalInt.empty(), true))));
	}

	@Test
	void commandValuesUseTheSameLimits() {
		assertEquals(0.5, RuleValues.rate("0.5"));
		assertEquals(0.0, RuleValues.rate("0"));
		assertEquals(100.0, RuleValues.rate("100"));
		assertEquals(2.5, RuleValues.chance("2.5"));
		assertEquals("chance 101 exceeds the maximum of 100",
				assertThrows(IllegalArgumentException.class, () -> RuleValues.chance("101")).getMessage());
		assertEquals(Integer.MAX_VALUE, RuleValues.limit("2147483647"));
		assertTrue(RuleValues.enchant("true"));
		assertFalse(RuleValues.enchant("false"));
	}
}
