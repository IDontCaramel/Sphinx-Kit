package net.caramel.sk.modules.sentinel.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SentinelConfigTest {
	@org.junit.jupiter.api.io.TempDir
	java.nio.file.Path dir;

	private static SentinelConfig legacy(String text) throws Exception {
		return SentinelConfig.FORMAT.legacy().getFirst().parse().parse(
				net.caramel.sk.core.SettingsTable.of(java.util.List.of(), net.caramel.sk.core.TomlFiles.parse(text)));
	}

	private static String splitFixture() throws Exception {
		try (var in = SentinelConfigTest.class.getResourceAsStream("/fixtures/sentinel-split.toml")) {
			return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		}
	}

	@Test
	void splitDefaultFileParsesWithFeaturesOn() throws Exception {
		SentinelConfig config = legacy(splitFixture());
		assertEquals(java.util.List.of(), config.validate());
		assertTrue(config.features.discord && config.features.whitelist && config.features.bans);
		assertEquals(new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(new SentinelConfig()),
				new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(config));
	}

	@Test
	void standaloneSentinelFileWithoutFeaturesParses() throws Exception {
		String standalone = splitFixture().replaceAll("(?s)\\[features].*", "").replace("sban_level = 3", "sban_level = 2");
		SentinelConfig config = legacy(standalone);
		assertEquals(2, config.permissions.sbanLevel);
		assertTrue(config.features.bans);
	}

	@Test
	void unconfiguredDefaultsAreValid() {
		assertEquals(java.util.List.of(), new SentinelConfig().validate());
	}

	@Test
	void rejectsCheckIntervalOutOfRange() {
		for (int seconds : new int[] {-1, 0, 4, 86_401, Integer.MAX_VALUE}) {
			SentinelConfig config = new SentinelConfig();
			config.bans.expiryCheckInterval = seconds;
			assertFalse(config.validate().isEmpty(), "interval " + seconds);
		}
	}

	@Test
	void rejectsUnusableDateFormatAndTimezone() {
		SentinelConfig badFormat = new SentinelConfig();
		badFormat.bans.dateFormat = "dd-MM-yyyy {";
		assertFalse(badFormat.validate().isEmpty());

		SentinelConfig badZone = new SentinelConfig();
		badZone.bans.timezone = "Mars/Olympus";
		assertFalse(badZone.validate().isEmpty());
	}

	@Test
	void rejectsMalformedIds() {
		SentinelConfig config = new SentinelConfig();
		config.bans.bannedRoleId = "not-an-id";
		assertEquals(java.util.List.of("bans", "banned_role_id"), config.validate().getFirst().path());
	}

	@Test
	void combinedTablesMapEnabledToTheFeatureSwitches() {
		SentinelConfig config = (SentinelConfig) net.caramel.sk.core.TestModules.section("sentinel", """
				[sentinel]
				enabled = true
				[sentinel.discord]
				enabled = false
				[sentinel.bans]
				enabled = false
				max_days = 7
				[sentinel.permissions]
				discord_admin_role_ids = ["123456789012345678"]
				""").settings();
		assertFalse(config.features.discord);
		assertTrue(config.features.whitelist);
		assertFalse(config.features.bans);
		assertEquals(7, config.bans.maxDays);
		assertEquals(java.util.List.of("123456789012345678"), config.permissions.discordAdminRoleIds);
	}

	@Test
	void combinedProblemsNameTheSettingAndNeverTheValue() {
		String text = """
				[sentinel.discord]
				token = "fake-secret-token-123"
				guild_id = "fake-secret-token-123"
				[sentinel.bans]
				enabled = "fake-secret-token-123"
				""";
		java.util.List<String> problems = net.caramel.sk.core.TestModules.problems("sentinel", text);
		assertEquals(java.util.List.of("config/sphinx-kit/sphinx-kit.toml · line 5, column 11: Sentinel · sentinel.bans.enabled must be true or false."), problems);
		problems = net.caramel.sk.core.TestModules.problems("sentinel", text.replace("enabled = \"fake-secret-token-123\"", "max_days = 0"));
		assertEquals(java.util.List.of(
				"config/sphinx-kit/sphinx-kit.toml · line 3, column 12: Sentinel · sentinel.discord.guild_id must be empty or a Discord ID of 17 to 20 digits.",
				"config/sphinx-kit/sphinx-kit.toml · line 5, column 12: Sentinel · sentinel.bans.max_days must be at least 1."), problems);
		assertEquals(java.util.List.of("config/sphinx-kit/sphinx-kit.toml · line 2, column 9: Sentinel · sentinel.bans.token is not a known setting."),
				net.caramel.sk.core.TestModules.problems("sentinel", "[sentinel.bans]\ntoken = \"fake-secret-token-123\"\n"));
		assertEquals(java.util.List.of("config/sphinx-kit/sphinx-kit.toml · line 2, column 12: Sentinel · sentinel.bans.max_days must be a whole number."),
				net.caramel.sk.core.TestModules.problems("sentinel", "[sentinel.bans]\nmax_days = \"fake-secret-token-123\"\n"));
		assertEquals(java.util.List.of("config/sphinx-kit/sphinx-kit.toml · line 1, column 1: Sentinel · sentinel.features is not a known setting."),
				net.caramel.sk.core.TestModules.problems("sentinel", "[sentinel.features]\nbans = false\n"));
	}
}
