package net.caramel.sphinx.modules.density.config;

import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OreDensityConfigFileTest {
	private static final Identifier DIAMOND = Identifier.parse("minecraft:diamond_ore");
	private static final Identifier DEEPSLATE = Identifier.parse("minecraft:deepslate_diamond_ore");

	@TempDir
	Path dir;

	@Test
	void readsAreYouDenseFiles() throws Exception {
		Path file = dir.resolve("density.toml");
		Files.writeString(file, "[ores]\n\"minecraft:diamond_ore\" = 0.5\n\"minecraft:deepslate_diamond_ore\" = 0\n\"minecraft:iron_ore\" = 1.0\n");
		var result = new OreDensityConfigFile(file).load();
		assertEquals(List.of(), result.issues());
		assertEquals(Map.of(DIAMOND, 0.5, DEEPSLATE, 0.0), result.config().overrides());
	}

	@Test
	void oresThatAreNotATableAreAnError() throws Exception {
		Path file = dir.resolve("density.toml");
		Files.writeString(file, "ores = false\n");
		assertThrows(java.io.IOException.class, () -> new OreDensityConfigFile(file).load());
		Files.writeString(file, "# nothing yet\n");
		assertEquals(Map.of(), new OreDensityConfigFile(file).load().config().overrides());
	}

	@Test
	void reportsBadEntriesAndKeepsGoodOnes() throws Exception {
		Path file = dir.resolve("density.toml");
		Files.writeString(file, "[ores]\n\"minecraft:diamond_ore\" = 0.5\n\"Bad Id\" = 1.0\n\"minecraft:a\" = \"x\"\n"
				+ "\"minecraft:b\" = nan\n\"minecraft:c\" = -1\n\"minecraft:d\" = 11\n");
		var result = new OreDensityConfigFile(file).load();
		assertEquals(Map.of(DIAMOND, 0.5), result.config().overrides());
		assertEquals(List.of(ConfigIssue.Kind.MALFORMED_IDENTIFIER, ConfigIssue.Kind.NOT_A_NUMBER, ConfigIssue.Kind.NON_FINITE,
						ConfigIssue.Kind.BELOW_MINIMUM, ConfigIssue.Kind.ABOVE_MAXIMUM),
				result.issues().stream().map(ConfigIssue::kind).sorted().toList());
	}

	@Test
	void savedFileReadsBack() throws Exception {
		Path file = dir.resolve("density.toml");
		var config = new OreDensityConfig(Map.of(DIAMOND, 2.5, DEEPSLATE, 2.5));
		new OreDensityConfigFile(file).save(config);
		assertEquals(config.overrides(), new OreDensityConfigFile(file).load().config().overrides());
		assertTrue(new OreDensityConfigFile(dir.resolve("absent.toml")).load().config().overrides().isEmpty());
	}
}
