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

	/** The death a permission is tied to and the server tick of the latest pickup. */
	private record Use(UUID death, int tick) {
	}

	/** How each permission was used, or empty while unused. */
	private static final Map<Pair, Optional<Use>> GRANTS = new HashMap<>();

	private PickupGrants() {
	}

	/**
	 * Takes away {@code friend}'s permission, or gives a new one if there is none. A permission last used at least
	 * {@link DeathProtection#RESERVED_TICKS} ago is replaced, so one from an old death does not have to be taken away first.
	 *
	 * @return whether {@code friend} now has a permission
	 */
	static boolean toggle(UUID owner, UUID friend, int tick) {
		Pair pair = new Pair(owner, friend);
		Optional<Use> current = GRANTS.get(pair);
		if (current != null && (current.isEmpty() || tick - current.get().tick() < DeathProtection.RESERVED_TICKS)) {
			GRANTS.remove(pair);
			return false;
		}
		GRANTS.put(pair, Optional.empty());
		return true;
	}

	public static boolean allows(UUID owner, UUID friend, UUID death) {
		Optional<Use> use = GRANTS.get(new Pair(owner, friend));
		return use != null && (use.isEmpty() || use.get().death().equals(death));
	}

	/** Ties the permission to {@code death} once something from it was picked up. */
	public static void use(UUID owner, UUID friend, UUID death, int tick) {
		GRANTS.put(new Pair(owner, friend), Optional.of(new Use(death, tick)));
	}

	static void clear() {
		GRANTS.clear();
	}
}
