package net.caramel.sk.modules.sentinel.discord;

import net.caramel.sk.modules.sentinel.SentinelModule;
import net.caramel.sk.modules.sentinel.data.SentinelData;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.entities.channel.middleman.GuildMessageChannel;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.utils.FileUpload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserWhiteListEntry;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * {@code /sentinel link-existing}: links players who were whitelisted before the bot was installed to the
 * Discord user who posted their name in a channel. Only adds links. The whitelist and roles stay as they are.
 */
final class LinkExistingCommand {
	private LinkExistingCommand() {
	}

	/** Reads the whole channel, which can take minutes, so call it off the Discord and server threads. */
	static void run(InteractionHook hook, GuildMessageChannel channel, boolean preview) {
		try {
			linkAll(hook, channel, preview);
		} catch (Exception e) {
			SentinelModule.LOGGER.error("Linking existing players from #{} failed", channel.getName(), e);
			hook.editOriginal("Linking existing players failed, see the server log. Links made before the error are kept.")
					.queue(null, LinkExistingCommand::replyFailed);
		}
	}

	private static void linkAll(InteractionHook hook, GuildMessageChannel channel, boolean preview) throws Exception {
		SentinelData data = SentinelModule.data();
		Map<String, List<NameAndId>> unlinked = whitelisted().stream()
				.filter(account -> data.linkByUuid(account.id()).isEmpty())
				.collect(Collectors.groupingBy(account -> account.name().toLowerCase(Locale.ROOT), TreeMap::new,
						Collectors.toList()));
		if (unlinked.isEmpty()) {
			hook.editOriginal("Every whitelisted player is already linked.").queue(null, LinkExistingCommand::replyFailed);
			return;
		}

		NameMatcher matcher = new NameMatcher(unlinked.keySet());
		Map<String, String> usernames = new HashMap<>();
		Map<String, Boolean> alreadyLinked = new HashMap<>();
		int messages = 0;
		for (Message message : channel.getIterableHistory().cache(false)) {
			messages++;
			User author = message.getAuthor();
			if (author.isBot() || author.isSystem() || message.isWebhookMessage()) continue;
			if (alreadyLinked.computeIfAbsent(author.getId(), id -> data.linkByDiscord(id).isPresent())) continue;
			usernames.put(author.getId(), author.getName());
			matcher.add(author.getId(), message.getContentRaw());
		}
		NameMatcher.Result result = matcher.result();

		List<String> linked = new ArrayList<>();
		List<String> unclear = new ArrayList<>();
		List<String> missing = new ArrayList<>();
		unlinked.forEach((key, accounts) -> {
			NameAndId account = accounts.getFirst();
			String discordId = result.matched().get(key);
			if (accounts.size() > 1) {
				unclear.add(account.name() + ": on the whitelist " + accounts.size() + " times with different UUIDs");
			} else if (result.unclear().containsKey(key)) {
				unclear.add(account.name() + ": " + result.unclear().get(key).stream()
						.map(id -> describe(id, usernames)).sorted().collect(Collectors.joining(", ")));
			} else if (discordId == null) {
				missing.add(account.name());
			} else if (preview || data.tryLink(discordId, account.id(), account.name()) == SentinelData.LinkResult.LINKED) {
				linked.add(account.name() + ": " + describe(discordId, usernames));
			} else {
				unclear.add(account.name() + ": " + describe(discordId, usernames) + ", linked elsewhere during the scan");
			}
		});

		String linkedTitle = preview ? "Would link" : "Linked";
		String report = section(linkedTitle, linked)
				+ section("Unclear, not linked (several users posted the name, or one user posted several names)", unclear)
				+ section("No message found", missing);
		// Discord drops the reply when the scan takes over 15 minutes, so the log has the full result too.
		SentinelModule.LOGGER.info("Read {} messages in #{} for existing players\n{}", messages, channel.getName(), report);
		hook.editOriginal("Read " + messages + " messages in " + channel.getAsMention() + ". " + linkedTitle + ": "
						+ linked.size() + ", unclear: " + unclear.size() + ", not found: " + missing.size() + "."
						+ (preview ? " Nothing was saved. Run it again without preview to save these links." : ""))
				.setFiles(FileUpload.fromData(report.getBytes(StandardCharsets.UTF_8), "existing-players.txt"))
				.queue(null, LinkExistingCommand::replyFailed);
	}

	private static List<NameAndId> whitelisted() throws Exception {
		CompletableFuture<List<NameAndId>> accounts = new CompletableFuture<>();
		SentinelModule.onServerThread(() -> {
			MinecraftServer server = SentinelModule.server();
			List<NameAndId> found = new ArrayList<>();
			for (UserWhiteListEntry entry : server.getPlayerList().getWhiteList().getEntries()) {
				if (entry.getUser() != null) found.add(entry.getUser());
			}
			accounts.complete(found);
		});
		// The server drops queued tasks once it is stopping, so don't wait forever.
		return accounts.get(30, TimeUnit.SECONDS);
	}

	private static String describe(String discordId, Map<String, String> usernames) {
		return usernames.get(discordId) + " (" + discordId + ")";
	}

	private static String section(String title, List<String> lines) {
		return title + ": " + lines.size() + "\n" + lines.stream().map(line -> "  " + line + "\n").collect(Collectors.joining())
				+ "\n";
	}

	private static void replyFailed(Throwable error) {
		SentinelModule.LOGGER.warn("Could not answer /sentinel link-existing", error);
	}
}
