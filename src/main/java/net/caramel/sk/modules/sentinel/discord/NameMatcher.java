package net.caramel.sk.modules.sentinel.discord;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * Works out which Discord user belongs to which Minecraft name from old messages, ignoring case.
 * A message with nothing but the name counts for more than one that mentions it, so "Steve is whitelisted"
 * from staff does not compete with the "Steve" the player sent.
 */
final class NameMatcher {
	/**
	 * Names are lower case. {@code matched} maps a name to a Discord ID. {@code unclear} maps a name to every
	 * possible ID, when several users posted it or its only user also posted other names.
	 */
	record Result(Map<String, String> matched, Map<String, Set<String>> unclear) {}

	private static final Pattern WORD = Pattern.compile("[a-z0-9_]+");

	private final Set<String> names = new HashSet<>();
	/** Discord IDs by the name they posted on its own. */
	private final Map<String, Set<String>> exact = new HashMap<>();
	/** Discord IDs by the name they mentioned in a longer message. */
	private final Map<String, Set<String>> mentioned = new HashMap<>();

	NameMatcher(Collection<String> names) {
		for (String name : names) this.names.add(name.toLowerCase(Locale.ROOT));
	}

	void add(String discordId, String content) {
		// Discord keeps the backslashes people type to stop underscores from turning into italics.
		String text = content.replace("\\", "").strip().toLowerCase(Locale.ROOT);
		if (names.contains(text)) {
			exact.computeIfAbsent(text, name -> new HashSet<>()).add(discordId);
			return;
		}
		WORD.matcher(text).results().map(MatchResult::group).filter(names::contains)
				.forEach(name -> mentioned.computeIfAbsent(name, key -> new HashSet<>()).add(discordId));
	}

	Result result() {
		Map<String, Set<String>> candidates = new TreeMap<>(mentioned);
		candidates.putAll(exact);

		Map<String, Integer> exactNames = namesPerUser(exact);
		Map<String, Integer> allNames = namesPerUser(candidates);
		Map<String, String> matched = new TreeMap<>();
		Map<String, Set<String>> unclear = new TreeMap<>();
		candidates.forEach((name, users) -> {
			Map<String, Integer> namesPerUser = exact.containsKey(name) ? exactNames : allNames;
			String user = users.iterator().next();
			if (users.size() == 1 && namesPerUser.get(user) == 1) {
				matched.put(name, user);
			} else {
				unclear.put(name, users);
			}
		});
		return new Result(matched, unclear);
	}

	private static Map<String, Integer> namesPerUser(Map<String, Set<String>> usersByName) {
		Map<String, Integer> counts = new HashMap<>();
		usersByName.values().forEach(users -> users.forEach(user -> counts.merge(user, 1, Integer::sum)));
		return counts;
	}
}
