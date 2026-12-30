package net.caramel.sk.modules.itemmanager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PickupGrantsTest {
	private static final UUID OWNER = new UUID(0, 1);
	private static final UUID FRIEND = new UUID(0, 2);
	private static final UUID DEATH = new UUID(0, 3);
	private static final UUID OTHER_DEATH = new UUID(0, 4);

	@AfterEach
	void clear() {
		PickupGrants.clear();
	}

	@Test
	void togglesAnUnusedPermission() {
		assertTrue(PickupGrants.toggle(OWNER, FRIEND, 0));
		assertTrue(PickupGrants.allows(OWNER, FRIEND, DEATH));
		assertFalse(PickupGrants.toggle(OWNER, FRIEND, DeathProtection.RESERVED_TICKS));
		assertFalse(PickupGrants.allows(OWNER, FRIEND, DEATH));
	}

	@Test
	void takesAwayARecentlyUsedPermission() {
		PickupGrants.toggle(OWNER, FRIEND, 0);
		PickupGrants.use(OWNER, FRIEND, DEATH, 100);
		assertFalse(PickupGrants.toggle(OWNER, FRIEND, 99 + DeathProtection.RESERVED_TICKS));
		assertFalse(PickupGrants.allows(OWNER, FRIEND, DEATH));
	}

	@Test
	void replacesAPermissionFromAnOldDeath() {
		PickupGrants.toggle(OWNER, FRIEND, 0);
		PickupGrants.use(OWNER, FRIEND, DEATH, 100);
		assertFalse(PickupGrants.allows(OWNER, FRIEND, OTHER_DEATH));
		assertTrue(PickupGrants.toggle(OWNER, FRIEND, 100 + DeathProtection.RESERVED_TICKS));
		assertTrue(PickupGrants.allows(OWNER, FRIEND, OTHER_DEATH));
	}
}
