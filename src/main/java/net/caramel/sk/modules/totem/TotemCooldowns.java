package net.caramel.sk.modules.totem;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * When each player last used a totem, in server ticks. Kept by player ID because vanilla's item cooldowns are lost
 * on relogging and respawning.
 */
final class TotemCooldowns {
	private static final int TICKS_PER_SECOND = 20;

	private final Map<UUID, Integer> lastUses = new HashMap<>();

	void used(UUID player, int now) {
		lastUses.put(player, now);
	}

	/** Ticks until {@code player} can use a totem again under a cooldown of {@code seconds}, or 0 when they can now. */
	long remaining(UUID player, int now, int seconds) {
		Integer last = lastUses.get(player);
		if (last == null) return 0;
		return Math.max(0, (long) seconds * TICKS_PER_SECOND - (now - last));
	}

	void clear() {
		lastUses.clear();
	}
}
