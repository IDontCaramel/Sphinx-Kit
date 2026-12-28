package net.caramel.sk.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.caramel.sk.modules.density.config.OreDensityConfig;
import net.caramel.sk.modules.itemmanager.ItemManagerSettings;
import net.caramel.sk.modules.locksmith.LocksmithSettings;
import net.caramel.sk.modules.sentinel.config.SentinelConfig;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegacyImportTest {
	private static final List<SkConfig.ModuleFormat> MODULES = TestModules.ALL;
	private static final ObjectMapper FIELDS = new ObjectMapper();

	/** Sentinel's split file with every kind of value an operator may have changed. */
	static final String SENTINEL = """
			# Sentinel configuration, edited by hand.
			[discord]
			token = "fake-token-for-tests"
			guild_id = "123456789012345678"

			[whitelist]
			channel_id = "223456789012345678" # the #whitelist channel
			add_role_id = ""
			remove_role_id = ''
			success_emoji = "🎉"
			not_found_message = "Kein Spieler „{username}“ gefunden"
			already_linked_message = "You already whitelisted **{linked}**."
			account_taken_message = "**{username}** is taken \\\\ sorry \\"friend\\""
			error_message = "Something went wrong."

			[bans]
			log_channel_id = "323456789012345678"
			banned_role_id = ""
			max_days = 30
			expiry_check_interval = 5
			date_format = "yyyy-MM-dd HH:mm"
			timezone = "Europe/Amsterdam"
			log_message = \"""
			{user}
			Ends: {ends}
			  Reason: {reason}\"""
			kick_message = '''
			Banned until {ends}.'''

			[permissions]
			sban_level = 2
			reload_level = 3
			discord_admin_role_ids = ["523456789012345678", "623456789012345678"]

			[features]
			discord = true
			whitelist = false
			bans = true
			""";

	@TempDir
	Path config;

	private Path write(String relative, String text) throws IOException {
		Path file = config.resolve(relative);
		Files.createDirectories(file.getParent());
		Files.writeString(file, text);
		return file;
	}

	private SkConfig.Document current() {
		return SkConfig.read(config.resolve("sphinx-kit/sphinx-kit.toml"), MODULES, SettingsFiles.DEFAULT);
	}

	private static Map<String, SkConfig.Section> sections(String text) {
		SkConfig.Document document = SkConfig.parse(text, MODULES);
		assertTrue(document.usable(), document.problems().toString());
		assertEquals(SkConfig.Layout.COMBINED, document.layout());
		Map<String, SkConfig.Section> sections = new TreeMap<>();
		for (SkConfig.ModuleFormat module : MODULES) {
			SkConfig.Section section = SkConfig.section(document, module);
			assertTrue(section.valid(), section.problems().toString());
			sections.put(module.id(), section);
		}
		return sections;
	}

	@Test
	void freshInstallWritesEveryDefaultWithoutComments() throws Exception {
		LegacyImport.Candidate candidate = LegacyImport.prepare(config, current(), MODULES, SettingsFiles.DEFAULT);
		assertFalse(candidate.text().contains("#"), candidate.text());
		assertTrue(candidate.text().startsWith("[locksmith]\nenabled = true\ndefault_spawn_radius = 100\n\n[sentinel]\nenabled = true\n\n[sentinel.discord]\nenabled = true\ntoken = \"\"\n"),
				candidate.text());
		assertTrue(candidate.text().contains("\n[density.ores]\n"), candidate.text());
		assertFalse(candidate.text().contains("[item-manager.items"), candidate.text());
		Map<String, SkConfig.Section> sections = sections(candidate.text());
		sections.values().forEach(section -> assertTrue(section.enabled()));
		assertEquals(fields(new SentinelConfig()), fields(sections.get("sentinel").settings()));
		assertEquals(new LocksmithSettings(100), sections.get("locksmith").settings());
		assertEquals(ItemManagerSettings.DEFAULT, sections.get("item-manager").settings());
		assertEquals(Map.of("locksmith", "defaults", "sentinel", "defaults", "density", "defaults", "item-manager", "defaults", "towns", "defaults", "totem", "defaults"), candidate.sources());
		try (Stream<Path> files = Files.walk(config)) {
			assertEquals(List.of(config), files.toList(), "preparing writes nothing");
		}
	}

	@Test
	void threeModuleSwitchesKeepItemManagerOnAndFalseSwitchesOff() throws Exception {
		write("sphinx-kit/sphinx-kit.toml", "# old switches\n[modules]\nlocksmith = true\nsentinel = false\ndensity = true\n");
		LegacyImport.Candidate candidate = LegacyImport.prepare(config, current(), MODULES, SettingsFiles.DEFAULT);
		assertEquals(Map.of("locksmith", true, "sentinel", false, "density", true, "item-manager", true, "towns", true, "totem", true), candidate.switches());
		Map<String, SkConfig.Section> sections = sections(candidate.text());
		assertFalse(sections.get("sentinel").enabled());
		assertTrue(sections.get("item-manager").enabled());
	}

	@Test
	void fourModuleSwitchesAndEveryModuleFileImportIncludingDisabledOnes() throws Exception {
		write("sphinx-kit/sphinx-kit.toml", "[modules]\nlocksmith = false\nsentinel = false\ndensity = false\nitem-manager = false\n");
		write("sphinx-kit/locksmith.toml", "# Locksmith\n[shops]\n# radius\ndefault_spawn_radius = 0\n");
		write("sphinx-kit/sentinel.toml", SENTINEL);
		write("sphinx-kit/density.toml", "[ores]\n\"minecraft:diamond_ore\" = 0.5\n\"minecraft:deepslate_diamond_ore\" = 0.5\n\"minecraft:coal_ore\" = 1.0\n");
		write("sphinx-kit/item-manager.toml", """
				# Item Manager rules.
				[limits]
				count_bundle_contents = false
				count_shulker_contents = true

				[items."minecraft:elytra"]
				limit = 1

				[items.diamond]
				rate = 2
				enchant = false
				""");
		LegacyImport.Candidate candidate = LegacyImport.prepare(config, current(), MODULES, SettingsFiles.DEFAULT);
		Map<String, SkConfig.Section> sections = sections(candidate.text());
		sections.forEach((id, section) -> assertEquals(id.equals("towns") || id.equals("totem"), section.enabled(), id));

		assertEquals(new LocksmithSettings(0), sections.get("locksmith").settings());
		assertEquals(fields(legacy("sentinel", SENTINEL)), fields(sections.get("sentinel").settings()));
		assertEquals(Map.of(Identifier.parse("minecraft:diamond_ore"), 0.5, Identifier.parse("minecraft:deepslate_diamond_ore"), 0.5),
				((OreDensityConfig) sections.get("density").settings()).overrides());
		ItemManagerSettings items = (ItemManagerSettings) sections.get("item-manager").settings();
		assertFalse(items.countBundles());
		assertEquals(1, items.rule(Identifier.parse("minecraft:elytra")).limit().getAsInt());
		assertEquals(2.0, items.rule(Identifier.parse("minecraft:diamond")).rate());
		assertFalse(items.rule(Identifier.parse("minecraft:diamond")).enchant());
		assertFalse(candidate.text().contains("#"));
		assertTrue(candidate.text().contains("[item-manager.items.\"minecraft:elytra\"]\nlimit = 1\n"), candidate.text());
		assertEquals("config/sphinx-kit/sentinel.toml", candidate.sources().get("sentinel"));
	}

	@Test
	void sentinelValuesSurviveExactly() throws Exception {
		write("sphinx-kit/sentinel.toml", SENTINEL);
		SentinelConfig imported = (SentinelConfig) sections(LegacyImport.prepare(config, current(), MODULES, SettingsFiles.DEFAULT).text())
				.get("sentinel").settings();
		assertEquals("🎉", imported.whitelist.successEmoji);
		assertEquals("Kein Spieler „{username}“ gefunden", imported.whitelist.notFoundMessage);
		assertEquals("**{username}** is taken \\ sorry \"friend\"", imported.whitelist.accountTakenMessage);
		assertEquals("{user}\nEnds: {ends}\n  Reason: {reason}", imported.bans.logMessage);
		assertEquals("Banned until {ends}.", imported.bans.kickMessage);
		assertEquals("", imported.whitelist.removeRoleId);
		assertEquals(List.of("523456789012345678", "623456789012345678"), imported.permissions.discordAdminRoleIds);
		assertEquals(2, imported.permissions.sbanLevel);
		assertFalse(imported.features.whitelist);
		assertEquals("fake-token-for-tests", imported.discord.token);
	}

	@Test
	void standaloneFilesImportWhenNoSphinxFileExists() throws Exception {
		write("sentinel.toml", SENTINEL.substring(0, SENTINEL.indexOf("[features]")));
		write("are-you-dense.toml", "[ores]\n\"minecraft:diamond_ore\" = 0.25\n\n[ignored]\nkey = 1\n");
		LegacyImport.Candidate candidate = LegacyImport.prepare(config, current(), MODULES, SettingsFiles.DEFAULT);
		Map<String, SkConfig.Section> sections = sections(candidate.text());
		SentinelConfig sentinel = (SentinelConfig) sections.get("sentinel").settings();
		assertEquals(2, sentinel.permissions.sbanLevel);
		assertTrue(sentinel.features.discord && sentinel.features.whitelist && sentinel.features.bans);
		assertEquals(Map.of(Identifier.parse("minecraft:diamond_ore"), 0.25), ((OreDensityConfig) sections.get("density").settings()).overrides());
		assertEquals("config/sentinel.toml", candidate.sources().get("sentinel"));
		assertEquals("config/are-you-dense.toml", candidate.sources().get("density"));
	}

	@Test
	void skModuleFilesWinOverStandaloneFiles() throws Exception {
		write("are-you-dense.toml", "[ores]\n\"minecraft:diamond_ore\" = 0.25\n");
		write("sphinx-kit/density.toml", "[ores]\n\"minecraft:diamond_ore\" = 3.0\n");
		write("sentinel.toml", "[bans]\nmax_days = 7\n");
		write("sphinx-kit/sentinel.toml", "[bans]\nmax_days = 9\n");
		Map<String, SkConfig.Section> sections = sections(LegacyImport.prepare(config, current(), MODULES, SettingsFiles.DEFAULT).text());
		assertEquals(3.0, ((OreDensityConfig) sections.get("density").settings()).overrides().get(Identifier.parse("minecraft:diamond_ore")));
		assertEquals(9, ((SentinelConfig) sections.get("sentinel").settings()).bans.maxDays);
	}

	@Test
	void invalidSourceIsReportedAtItsOwnPathAndNothingIsWritten() throws Exception {
		write("sphinx-kit/sphinx-kit.toml", "[modules]\nlocksmith = false\n");
		write("sphinx-kit/locksmith.toml", "[shops]\ndefault_spawn_radius = -1\n");
		write("sentinel.toml", "[discord]\ntoken = \"fake-secret-token\"\nguild_id = \"fake-secret-token\"\n[bans]\nmax_days = 0\n");
		Map<Path, String> before = checksums();
		LegacyImport.Failure failure = assertThrows(LegacyImport.Failure.class,
				() -> LegacyImport.prepare(config, current(), MODULES, SettingsFiles.DEFAULT));
		assertEquals(List.of(
				"config/sphinx-kit/locksmith.toml · line 2, column 24: Locksmith · shops.default_spawn_radius must be a whole number of at least 0.",
				"config/sentinel.toml · line 3, column 12: Sentinel · discord.guild_id must be empty or a Discord ID of 17 to 20 digits.",
				"config/sentinel.toml · line 5, column 12: Sentinel · bans.max_days must be at least 1."),
				failure.problems().stream().map(ConfigProblem::toString).toList());
		assertFalse(failure.problems().toString().contains("fake-secret-token"));
		assertEquals(before, checksums());
	}

	@Test
	void malformedSourceReportsTheParserPosition() throws Exception {
		write("sphinx-kit/item-manager.toml", "[limits]\ncount_bundle_contents = maybe\n");
		LegacyImport.Failure failure = assertThrows(LegacyImport.Failure.class,
				() -> LegacyImport.prepare(config, current(), MODULES, SettingsFiles.DEFAULT));
		assertEquals("config/sphinx-kit/item-manager.toml · line 2, column 25: Item Manager · Invalid TOML.", failure.problems().getFirst().toString());
	}

	@Test
	void unknownSettingsInSourcesAreRejected() throws Exception {
		write("sphinx-kit/sentinel.toml", "[whitelist]\nchanel_id = \"1\"\n");
		LegacyImport.Failure failure = assertThrows(LegacyImport.Failure.class,
				() -> LegacyImport.prepare(config, current(), MODULES, SettingsFiles.DEFAULT));
		assertEquals("config/sphinx-kit/sentinel.toml · line 2, column 13: Sentinel · whitelist.chanel_id is not a known setting.",
				failure.problems().getFirst().toString());
	}

	@Test
	void readsEachChosenFileOnceAndWritesNothing() throws Exception {
		write("sphinx-kit/sphinx-kit.toml", "[modules]\nlocksmith = true\n");
		write("sphinx-kit/locksmith.toml", "[shops]\ndefault_spawn_radius = 5\n");
		write("sphinx-kit/sentinel.toml", SENTINEL);
		write("sentinel.toml", "[bans]\nmax_days = 7\n");
		write("are-you-dense.toml", "[ores]\n");
		Map<Path, String> before = checksums();
		Map<String, Integer> reads = new ConcurrentHashMap<>();
		SettingsFiles probe = new SettingsFiles() {
			@Override
			protected void trace(String operation, Path file) {
				reads.merge(operation + " " + config.relativize(file), 1, Integer::sum);
			}
		};
		LegacyImport.prepare(config, SkConfig.read(config.resolve("sphinx-kit/sphinx-kit.toml"), MODULES, probe), MODULES, probe);
		assertEquals(Map.of("read sphinx-kit/sphinx-kit.toml", 1, "read sphinx-kit/locksmith.toml", 1, "read sphinx-kit/sentinel.toml", 1,
				"read are-you-dense.toml", 1), reads);
		assertEquals(before, checksums());
	}

	@Test
	void recognizesCombinedMixedAndAmbiguousFiles() {
		String combined = "[locksmith]\nenabled = false\n";
		assertEquals(SkConfig.Layout.COMBINED, SkConfig.parse(combined, MODULES).layout());
		assertThrows(IllegalArgumentException.class,
				() -> LegacyImport.prepare(config, SkConfig.parse(combined, MODULES), MODULES, SettingsFiles.DEFAULT));

		SkConfig.Document mixed = SkConfig.parse("[modules]\nlocksmith = true\n\n[density]\nenabled = true\n", MODULES);
		assertEquals("config/sphinx-kit/sphinx-kit.toml · line 1, column 1: modules is the old switch table and cannot be mixed with module tables. "
				+ "Move each switch to enabled in its module's table, then delete [modules].", mixed.problems().getFirst().toString());
		assertFalse(SkConfig.parse("", MODULES).usable());
		assertFalse(SkConfig.parse("# nothing here\n", MODULES).usable());
		assertEquals("config/sphinx-kit/sphinx-kit.toml · line 3, column 11: Locksmith · locksmith.enabled must be true or false.",
				SkConfig.parse("[locksmith]\n\nenabled = \"yes\"\n", MODULES).problems().getFirst().toString());
		assertEquals("config/sphinx-kit/sphinx-kit.toml · line 2, column 9: modules.shops is not a Sphinx Kit module, expected one of locksmith, sentinel, density, item-manager, towns, totem.",
				SkConfig.parse("[modules]\nshops = true\n", MODULES).problems().getFirst().toString());
		assertEquals("config/sphinx-kit/sphinx-kit.toml · line 1, column 1: Invalid TOML.",
				SkConfig.parse("[modules\n", MODULES).problems().getFirst().toString().replaceFirst("column \\d+", "column 1"));
	}

	@Test
	void missingSwitchesFileIsAFreshInstall() {
		assertEquals(SkConfig.Layout.FRESH, current().layout());
		assertTrue(current().usable());
	}

	private Object legacy(String id, String text) throws Exception {
		SettingsFormat<?> format = TestModules.module(id).format();
		return format.legacy().getFirst().parse().parse(SettingsTable.of(List.of(), TomlFiles.parse(text)));
	}

	private static JsonNode fields(Object settings) {
		return FIELDS.valueToTree(settings);
	}

	private Map<Path, String> checksums() throws Exception {
		Map<Path, String> sums = new TreeMap<>();
		try (Stream<Path> files = Files.walk(config)) {
			for (Path file : files.filter(Files::isRegularFile).toList()) {
				sums.put(config.relativize(file), HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))));
			}
		}
		return sums;
	}
}
