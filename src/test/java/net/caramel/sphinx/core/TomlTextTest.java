package net.caramel.sphinx.core;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TomlTextTest {
	private static final String FILE = """
			# Operator notes stay where they are.
			[locksmith]
			enabled = true
			default_spawn_radius = 100 # spawn area

			[sentinel.bans]
			log_message = \"""
			[not a table]
			radius = 5\"""
			max_days = 365
			ids = [
			  "1", # first
			  "2",
			]

			[item-manager.items."minecraft:elytra"]
			limit = 1
			""";

	@Test
	void locatesValuesAndHeaders() {
		assertArrayEquals(new int[] {4, 24}, TomlText.locate(FILE, List.of("locksmith", "default_spawn_radius")));
		assertArrayEquals(new int[] {10, 12}, TomlText.locate(FILE, List.of("sentinel", "bans", "max_days")));
		assertArrayEquals(new int[] {17, 9}, TomlText.locate(FILE, List.of("item-manager", "items", "minecraft:elytra", "limit")));
		assertArrayEquals(new int[] {6, 1}, TomlText.locate(FILE, List.of("sentinel", "bans")));
	}

	@Test
	void keysInsideMultilineStringsAreNotSettings() {
		// The nearest written parent is the table, never the text inside the message.
		assertArrayEquals(new int[] {6, 1}, TomlText.locate(FILE, List.of("sentinel", "bans", "radius")));
	}

	@Test
	void locatesDottedKeysAndFallsBackToTheWrittenParent() {
		String text = "[density]\nores.\"minecraft:diamond_ore\" = 2\n[item-manager]\nitems = { diamond = { rate = -1 } }\n";
		assertArrayEquals(new int[] {2, 32}, TomlText.locate(text, List.of("density", "ores", "minecraft:diamond_ore")));
		assertArrayEquals(new int[] {4, 9}, TomlText.locate(text, List.of("item-manager", "items", "diamond", "rate")));
	}

	@Test
	void givesNoPositionForLayoutsItCannotFollow() {
		assertNull(TomlText.locate("[[locksmith]]\nx = 1\n", List.of("locksmith", "x")));
		assertNull(TomlText.locate("[a]\nx = 1\n", List.of("b", "y")));
	}

	@Test
	void replacesAValueAndKeepsEverythingElse() throws IOException {
		String edited = TomlText.apply(FILE, List.of(new TomlEdit.Put(List.of("locksmith"), "default_spawn_radius", 42)));
		assertEquals(FILE.replace("default_spawn_radius = 100 # spawn area", "default_spawn_radius = 42 # spawn area"), edited);
	}

	@Test
	void addsKeysToExistingTablesAndNewTablesAfterTheModule() throws IOException {
		String edited = TomlText.apply(FILE, List.of(
				new TomlEdit.Put(List.of("sentinel", "bans"), "banned_role_id", "423456789012345678"),
				new TomlEdit.Put(List.of("item-manager", "items", "minecraft:diamond"), "rate", 2.0)));
		assertEquals(FILE.replace("  \"2\",\n]\n", "  \"2\",\n]\nbanned_role_id = \"423456789012345678\"\n")
				+ "\n[item-manager.items.\"minecraft:diamond\"]\nrate = 2.0\n", edited);
	}

	@Test
	void removesKeysAndEmptyTablesWithoutLeavingGaps() throws IOException {
		String edited = TomlText.apply(FILE, List.of(
				new TomlEdit.Remove(List.of("item-manager", "items", "minecraft:elytra"), "limit"),
				new TomlEdit.DropEmptyTable(List.of("item-manager", "items", "minecraft:elytra")),
				new TomlEdit.Remove(List.of("locksmith"), "not_there")));
		assertEquals(FILE.substring(0, FILE.indexOf("\n[item-manager")), edited);
	}

	@Test
	void writesMultilineAndUnicodeText() throws IOException {
		String message = "Ban ends: {ends}\n\"Reason\": {reason} \\ ✅ \t";
		String edited = TomlText.apply("[sentinel.bans]\nmax_days = 1\n", List.of(new TomlEdit.Put(List.of("sentinel", "bans"), "kick_message", message)));
		assertEquals(message, TomlFiles.parse(edited).path("sentinel").path("bans").path("kick_message").asText());
	}

	@Test
	void keepsWindowsLineEndings() throws IOException {
		String edited = TomlText.apply("[locksmith]\r\nenabled = true\r\n", List.of(new TomlEdit.Put(List.of("locksmith"), "default_spawn_radius", 5)));
		assertEquals("[locksmith]\r\nenabled = true\r\ndefault_spawn_radius = 5\r\n", edited);
	}

	@Test
	void refusesKeysWrittenInAnotherForm() {
		for (String text : List.of("[item-manager]\nitems = { \"minecraft:diamond\" = { rate = 2.0 } }\n",
				"[item-manager]\nitems.\"minecraft:diamond\".rate = 2.0\n",
				"item-manager.items.\"minecraft:diamond\".rate = 2.0\n")) {
			assertThrows(IOException.class, () -> TomlText.apply(text,
					List.of(new TomlEdit.Put(List.of("item-manager", "items", "minecraft:diamond"), "rate", 3.0))), text);
		}
	}

	@Test
	void refusesToEditInvalidToml() {
		assertThrows(TomlFiles.SyntaxException.class, () -> TomlText.apply("[locksmith\n", List.of()));
	}
}
