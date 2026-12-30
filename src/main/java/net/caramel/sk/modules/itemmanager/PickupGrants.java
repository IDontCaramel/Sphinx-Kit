package net.caramel.sk.modules.itemmanager;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * One-time permissions from {@code /pickup allow}. The first drop a player picks up ties the permission to that
 * death, so it covers the rest of those drops but none from another death. Used on the server thread only and
 * forgotten when the server stops.
 */
public final class PickupGrants {
	private record Pair(UUID owner, UUID friend) {
	}

	/** The death each permission was used for, or empty while unused. */
	private static final Map<Pair, Optional<UUID>> GRANTS = new HashMap<>();

	private PickupGrants() {
	}

	/** Gives {@code friend} a new, unused permission. */
	static void allow(UUID owner, UUID friend) {
		GRANTS.put(new Pair(owner, friend), Optional.empty());
	}

	public static boolean allows(UUID owner, UUID friend, UUID death) {
		Optional<UUID> usedFor = GRANTS.get(new Pair(owner, friend));
		return usedFor != null && (usedFor.isEmpty() || usedFor.get().equals(death));
	}

	/** Ties the permission to {@code death} once something from it was picked up. */
	public static void use(UUID owner, UUID friend, UUID death) {
		GRANTS.put(new Pair(owner, friend), Optional.of(death));
	}

	static void clear() {
		GRANTS.clear();
	}
}
