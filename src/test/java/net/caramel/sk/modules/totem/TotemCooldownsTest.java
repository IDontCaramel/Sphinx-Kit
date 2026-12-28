package net.caramel.sk.modules.totem;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TotemCooldownsTest {
	private static final UUID PLAYER = new UUID(0, 1);

	private final TotemCooldowns cooldowns = new TotemCooldowns();

	@Test
	void countsDownFromTheLastUse() {
		assertEquals(0, cooldowns.remaining(PLAYER, 100, 30));
		cooldowns.used(PLAYER, 100);
		assertEquals(600, cooldowns.remaining(PLAYER, 100, 30));
		assertEquals(1, cooldowns.remaining(PLAYER, 699, 30));
		assertEquals(0, cooldowns.remaining(PLAYER, 700, 30));
		assertEquals(0, cooldowns.remaining(new UUID(0, 2), 100, 30));
	}

	@Test
	void followsAChangedCooldown() {
		cooldowns.used(PLAYER, 100);
		assertEquals(0, cooldowns.remaining(PLAYER, 100, 0));
		assertEquals(100, cooldowns.remaining(PLAYER, 200, 10));
	}

	@Test
	void theLongestCooldownDoesNotOverflow() {
		cooldowns.used(PLAYER, 100);
		assertEquals(Integer.MAX_VALUE * 20L, cooldowns.remaining(PLAYER, 100, Integer.MAX_VALUE));
	}
}
