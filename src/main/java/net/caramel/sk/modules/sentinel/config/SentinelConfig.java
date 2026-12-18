package net.caramel.sk.modules.sentinel.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.toml.TomlMapper;
import net.caramel.sk.core.SettingsException;
import net.caramel.sk.core.SettingsFormat;
import net.caramel.sk.core.SettingsTable;
import net.caramel.sk.core.TomlFiles;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Sentinel's settings from its tables in config/sphinx-kit/sphinx-kit.toml. Fields are filled by Jackson. */
public final class SentinelConfig {
	public Discord discord = new Discord();
	public Whitelist whitelist = new Whitelist();
	public Bans bans = new Bans();
	public Permissions permissions = new Permissions();
	public Features features = new Features();

	public static final class Features {
		public boolean discord = true;
		public boolean whitelist = true;
		public boolean bans = true;
	}

	public static final class Discord {
		public String token = "";
		public String guildId = "";
	}

	public static final class Whitelist {
		public String channelId = "";
		public String addRoleId = "";
		public String removeRoleId = "";
		public String successEmoji = "✅";
		public String notFoundMessage = "username not found";
		public String alreadyLinkedMessage = "You already whitelisted **{linked}**. You can't whitelist another account.";
		public String accountTakenMessage = "**{username}** is already linked to another Discord account.";
		public String errorMessage = "Something went wrong while whitelisting. Please ask a staff member.";
	}

	public static final class Bans {
		public String logChannelId = "";
		public String bannedRoleId = "";
		public int maxDays = 365;
		public int expiryCheckInterval = 60;
		public String dateFormat = "dd-MM-yyyy HH:mm z";
		public String timezone = "";
		public String logMessage = "{user}\nBan ends: {ends}\nReason: {reason}";
		public String kickMessage = "You are banned from this server until {ends}.\nReason: {reason}";
	}

	public static final class Permissions {
		public int sbanLevel = 3;
		public int reloadLevel = 4;
		/** Roles allowed to use /sentinel in Discord besides members with Manage Server. */
		public List<String> discordAdminRoleIds = new ArrayList<>();
	}

	private static final int MIN_CHECK_INTERVAL = 5;
	private static final int MAX_CHECK_INTERVAL = 24 * 60 * 60;

	private static final TomlMapper MAPPER = TomlMapper.builder()
			.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
			.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
			.build();

	/** The three switches, written as {@code enabled} in their own tables in sphinx-kit.toml and as [features] before. */
	private static final List<String> FEATURES = List.of("discord", "whitelist", "bans");

	/**
	 * Sentinel's tables in sphinx-kit.toml. The feature switches are {@code enabled} keys in {@code [sentinel.discord]},
	 * {@code [sentinel.whitelist]} and {@code [sentinel.bans]}; every other table keeps Sentinel's keys.
	 */
	public static final SettingsFormat<SentinelConfig> FORMAT = new SettingsFormat<>(SentinelConfig::fromSection, SentinelConfig::write,
			List.of(new SettingsFormat.LegacySource<>("sphinx-kit/sentinel.toml", table -> bind(table.raw(), List.of(), false)),
					new SettingsFormat.LegacySource<>("sentinel.toml", table -> bind(table.raw(), List.of(), false))));

	private static SentinelConfig fromSection(SettingsTable table) throws SettingsException {
		table.allowOnly(Set.of("discord", "whitelist", "bans", "permissions"));
		ObjectNode legacy = ((ObjectNode) table.raw()).deepCopy();
		ObjectNode features = legacy.putObject("features");
		for (String feature : FEATURES) {
			SettingsTable sub = table.table(feature);
			if (!sub.has("enabled")) continue;
			features.put(feature, sub.bool("enabled", true));
			((ObjectNode) legacy.get(feature)).remove("enabled");
		}
		return bind(legacy, table.path(), true);
	}

	/** Binds Sentinel's settings and validates them. In the combined layout, a features.* path is reported as *.enabled. */
	private static SentinelConfig bind(JsonNode node, List<String> base, boolean combined) throws SettingsException {
		SentinelConfig config;
		try {
			config = MAPPER.treeToValue(node, SentinelConfig.class);
		} catch (JsonMappingException e) {
			List<String> path = new ArrayList<>(base);
			for (JsonMappingException.Reference reference : e.getPath()) {
				if (reference.getFieldName() != null) path.add(reference.getFieldName());
			}
			if (combined && path.size() == base.size() + 2 && path.get(base.size()).equals("features")) {
				path = new ArrayList<>(base);
				path.add(e.getPath().getLast().getFieldName());
				path.add("enabled");
			}
			throw new SettingsException(path, e instanceof UnrecognizedPropertyException ? "is not a known setting" : expected(e));
		} catch (JsonProcessingException e) {
			throw new SettingsException(base, "has a value of the wrong type or size");
		}
		List<SettingsException.Issue> problems = config.validate().stream()
				.map(issue -> new SettingsException.Issue(prefixed(base, issue.path()), issue.message())).toList();
		if (!problems.isEmpty()) throw new SettingsException(problems);
		return config;
	}

	private static String expected(JsonMappingException e) {
		Class<?> type = e instanceof MismatchedInputException mismatch ? mismatch.getTargetType() : null;
		if (type == String.class) return "must be text in quotes";
		if (type == int.class || type == Integer.class) return "must be a whole number";
		if (type == boolean.class || type == Boolean.class) return "must be true or false";
		if (type != null && List.class.isAssignableFrom(type)) return "must be a list of IDs in quotes";
		if (type != null && type.getEnclosingClass() == SentinelConfig.class) return "must be a table";
		return "has a value of the wrong type or size";
	}

	private static List<String> prefixed(List<String> base, List<String> path) {
		List<String> full = new ArrayList<>(base);
		full.addAll(path);
		return full;
	}

	/** Writes every setting, so an operator sees them all, message templates included. */
	private static void write(SentinelConfig config, TomlFiles.Table table) {
		table.table("discord")
				.put("enabled", config.features.discord)
				.put("token", config.discord.token)
				.put("guild_id", config.discord.guildId);
		table.table("whitelist")
				.put("enabled", config.features.whitelist)
				.put("channel_id", config.whitelist.channelId)
				.put("add_role_id", config.whitelist.addRoleId)
				.put("remove_role_id", config.whitelist.removeRoleId)
				.put("success_emoji", config.whitelist.successEmoji)
				.put("not_found_message", config.whitelist.notFoundMessage)
				.put("already_linked_message", config.whitelist.alreadyLinkedMessage)
				.put("account_taken_message", config.whitelist.accountTakenMessage)
				.put("error_message", config.whitelist.errorMessage);
		table.table("bans")
				.put("enabled", config.features.bans)
				.put("log_channel_id", config.bans.logChannelId)
				.put("banned_role_id", config.bans.bannedRoleId)
				.put("max_days", config.bans.maxDays)
				.put("expiry_check_interval", config.bans.expiryCheckInterval)
				.put("date_format", config.bans.dateFormat)
				.put("timezone", config.bans.timezone)
				.put("log_message", config.bans.logMessage)
				.put("kick_message", config.bans.kickMessage);
		table.table("permissions")
				.put("sban_level", config.permissions.sbanLevel)
				.put("reload_level", config.permissions.reloadLevel)
				.put("discord_admin_role_ids", List.copyOf(config.permissions.discordAdminRoleIds));
	}

	/**
	 * A copy that uses the {@code SENTINEL_TOKEN} environment variable as the bot token when it is set.
	 * Only the running module holds the copy, so the token is never written to a file.
	 */
	public SentinelConfig withEnvironmentToken() {
		String envToken = System.getenv("SENTINEL_TOKEN");
		if (envToken == null || envToken.isBlank()) return this;
		SentinelConfig copy = MAPPER.convertValue(this, SentinelConfig.class);
		copy.discord.token = envToken.strip();
		return copy;
	}

	/**
	 * Settings that can't be used as they are, by setting path. Empty when the config can be applied.
	 * Messages never repeat the value. An empty token or guild ID is not an error: it only turns Discord off.
	 */
	public List<SettingsException.Issue> validate() {
		List<SettingsException.Issue> problems = new ArrayList<>();
		checkId(problems, List.of("discord", "guild_id"), discord.guildId);
		checkId(problems, List.of("whitelist", "channel_id"), whitelist.channelId);
		checkId(problems, List.of("whitelist", "add_role_id"), whitelist.addRoleId);
		checkId(problems, List.of("whitelist", "remove_role_id"), whitelist.removeRoleId);
		checkId(problems, List.of("bans", "log_channel_id"), bans.logChannelId);
		checkId(problems, List.of("bans", "banned_role_id"), bans.bannedRoleId);
		if (permissions.discordAdminRoleIds.stream().anyMatch(id -> id == null || !id.matches("\\d{17,20}"))) {
			problems.add(new SettingsException.Issue(List.of("permissions", "discord_admin_role_ids"),
					"must list only Discord role IDs of 17 to 20 digits"));
		}
		if (bans.maxDays < 1) problems.add(new SettingsException.Issue(List.of("bans", "max_days"), "must be at least 1"));
		if (bans.expiryCheckInterval < MIN_CHECK_INTERVAL || bans.expiryCheckInterval > MAX_CHECK_INTERVAL) {
			problems.add(new SettingsException.Issue(List.of("bans", "expiry_check_interval"),
					"must be between " + MIN_CHECK_INTERVAL + " and " + MAX_CHECK_INTERVAL + " seconds"));
		}
		boolean zoneValid = true;
		try {
			zone();
		} catch (RuntimeException e) {
			zoneValid = false;
			problems.add(new SettingsException.Issue(List.of("bans", "timezone"), "must be empty or a time zone such as UTC or Europe/Amsterdam"));
		}
		if (zoneValid) {
			try {
				dateFormatter().format(Instant.now());
			} catch (RuntimeException e) {
				problems.add(new SettingsException.Issue(List.of("bans", "date_format"), "is not a usable date pattern"));
			}
		}
		if (permissions.sbanLevel < 0 || permissions.sbanLevel > 4) {
			problems.add(new SettingsException.Issue(List.of("permissions", "sban_level"), "must be from 0 to 4"));
		}
		if (permissions.reloadLevel < 0 || permissions.reloadLevel > 4) {
			problems.add(new SettingsException.Issue(List.of("permissions", "reload_level"), "must be from 0 to 4"));
		}
		return problems;
	}

	public ZoneId zone() {
		return bans.timezone.isBlank() ? ZoneId.systemDefault() : ZoneId.of(bans.timezone);
	}

	public DateTimeFormatter dateFormatter() {
		return DateTimeFormatter.ofPattern(bans.dateFormat).withZone(zone());
	}

	private static void checkId(List<SettingsException.Issue> problems, List<String> path, String value) {
		if (!value.isBlank() && !value.matches("\\d{17,20}")) {
			problems.add(new SettingsException.Issue(path, "must be empty or a Discord ID of 17 to 20 digits"));
		}
	}
}
