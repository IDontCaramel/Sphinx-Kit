package net.caramel.sk.modules.towns;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Invitations waiting for an answer. Not saved: a restart drops them. */
final class TownInvites {
	static final int VALID_MINUTES = 5;

	/** Holds the town itself, so an invitation does not carry over to a later town with the same name. */
	private record Invite(UUID player, Town town) {
	}

	private final Map<Invite, Long> expiries = new HashMap<>();

	/** False when the player already has an open invitation to this town, so owners cannot flood a player's chat. */
	boolean invite(UUID player, Town town, long now) {
		expiries.values().removeIf(expiry -> expiry <= now);
		return expiries.putIfAbsent(new Invite(player, town), now + VALID_MINUTES * 60_000L) == null;
	}

	/** Uses up the player's invitation to this town. False when there was none or it has expired. */
	boolean take(UUID player, Town town, long now) {
		Long expiry = expiries.remove(new Invite(player, town));
		return expiry != null && now < expiry;
	}

	void clear() {
		expiries.clear();
	}
}
