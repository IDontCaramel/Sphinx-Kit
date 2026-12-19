package net.caramel.sk.modules.towns;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TownInvitesTest {
	private static final long NOW = 1_000_000;
	private static final long EXPIRY = NOW + 300_000;
	private static final UUID OWNER = new UUID(0, 1);
	private static final UUID ALEX = new UUID(0, 2);

	private final TownInvites invites = new TownInvites();
	private final Town town = town();

	private static Town town() {
		return new Town("Alpha", OWNER, Map.of(OWNER, "Owner"), Optional.empty());
	}

	@Test
	void anInvitationWorksOnceForItsPlayer() {
		assertTrue(invites.invite(ALEX, town, NOW));
		assertFalse(invites.take(OWNER, town, NOW));
		assertTrue(invites.take(ALEX, town, EXPIRY - 1));
		assertFalse(invites.take(ALEX, town, EXPIRY - 1));
	}

	@Test
	void anInvitationExpiresAndCanThenBeRepeated() {
		invites.invite(ALEX, town, NOW);
		assertFalse(invites.invite(ALEX, town, EXPIRY - 1));
		assertTrue(invites.invite(ALEX, town, EXPIRY));
		assertFalse(invites.take(ALEX, town, EXPIRY + 300_000));
	}

	@Test
	void anInvitationDoesNotCoverALaterTownWithTheSameName() {
		invites.invite(ALEX, town, NOW);
		assertFalse(invites.take(ALEX, town(), NOW));
		assertTrue(invites.take(ALEX, town, NOW));
	}
}
