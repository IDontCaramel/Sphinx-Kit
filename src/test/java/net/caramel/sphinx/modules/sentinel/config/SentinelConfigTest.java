package net.caramel.sphinx.modules.sentinel.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SentinelConfigTest {
	@org.junit.jupiter.api.io.TempDir
	java.nio.file.Path dir;

	@Test
	void defaultFileParsesWithFeaturesOn() throws Exception {
		SentinelConfig config = SentinelConfig.load(dir.resolve("sentinel.toml"));
		assertEquals(java.util.List.of(), config.validate());
		assertTrue(config.features.discord && config.features.whitelist && config.features.bans);
	}

	@Test
	void importedSentinelFileParsesWithFeaturesSection() throws Exception {
		java.nio.file.Path file = dir.resolve("sentinel.toml");
		try (var in = SentinelConfig.class.getResourceAsStream("/sentinel-default.toml")) {
			String standalone = new String(in.readAllBytes()).replaceAll("(?s)\\[features].*", "")
					.replace("sban_level = 3", "sban_level = 2");
			java.nio.file.Files.writeString(file, standalone.stripTrailing() + "\n\n" + SentinelConfig.FEATURES_SECTION);
		}
		SentinelConfig config = SentinelConfig.load(file);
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
		assertTrue(config.validate().getFirst().contains("bans.banned_role_id"));
	}
}
