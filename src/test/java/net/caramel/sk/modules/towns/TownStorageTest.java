package net.caramel.sk.modules.towns;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.caramel.sk.modules.towns.TownStorage.AddResult;
import net.caramel.sk.modules.towns.TownStorage.CreateResult;
import net.caramel.sk.modules.towns.TownStorage.RemoveResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TownStorageTest {
	private static final TownsSettings DEFAULTS = new TownsSettings(3, 10);
	private static final long NOW = 1_000_000;
	private static final long DEADLINE = NOW + 3_600_000;
	private static final UUID OWNER = player(1);
	private static final UUID ALEX = player(2);
	private static final UUID PAT = player(3);

	private final TownStorage storage = new TownStorage();

	private static UUID player(int number) {
		return new UUID(0, number);
	}

	private Town town(String name, UUID owner, String ownerName) {
		assertEquals(CreateResult.CREATED, storage.create(name, owner, ownerName, NOW, DEFAULTS));
		return storage.byName(name).orElseThrow();
	}

	private Town established() {
		Town town = town("Alpha", OWNER, "Owner");
		assertEquals(AddResult.ADDED, storage.add(town, ALEX, "Alex", DEFAULTS));
		assertEquals(AddResult.ADDED, storage.add(town, PAT, "Pat", DEFAULTS));
		return town;
	}

	@Test
	void creatorOwnsTheTownAndNamesIgnoreCase() {
		Town town = town("Alpha", OWNER, "Owner");
		assertEquals(OWNER, town.owner());
		assertEquals(Map.of(OWNER, "Owner"), town.members());
		assertEquals(Optional.of(DEADLINE), town.deadline());
		assertTrue(storage.isDirty());

		storage.setDirty(false);
		assertEquals(CreateResult.NAME_TAKEN, storage.create("ALPHA", ALEX, "Alex", NOW, DEFAULTS));
		assertFalse(storage.isDirty());
		assertSame(town, storage.byName("aLPHa").orElseThrow());
		assertEquals(1, storage.towns().size());
	}

	@Test
	void aMinimumOfOneNeedsNoDeadline() {
		storage.create("Solo", OWNER, "Owner", NOW, new TownsSettings(1, 10));
		assertEquals(Optional.empty(), storage.byName("Solo").orElseThrow().deadline());
	}

	@Test
	void aPlayerIsInOneTownOnly() {
		Town alpha = town("Alpha", OWNER, "Owner");
		storage.add(alpha, ALEX, "Alex", DEFAULTS);
		assertEquals(CreateResult.ALREADY_IN_TOWN, storage.create("Beta", OWNER, "Owner", NOW, DEFAULTS));
		assertEquals(CreateResult.ALREADY_IN_TOWN, storage.create("Beta", ALEX, "Alex", NOW, DEFAULTS));
		Town beta = town("Beta", PAT, "Pat");
		storage.setDirty(false);
		assertEquals(AddResult.ALREADY_IN_TOWN, storage.add(beta, ALEX, "Alex", DEFAULTS));
		assertEquals(AddResult.ALREADY_IN_TOWN, storage.add(beta, OWNER, "Owner", DEFAULTS));
		assertFalse(storage.isDirty());
		assertEquals(Map.of(PAT, "Pat"), beta.members());
	}

	@Test
	void theHourDisbandsOnlyTownsStillBelowTheMinimum() {
		Town small = town("Small", player(10), "Ten");
		storage.add(small, player(11), "Eleven", DEFAULTS);
		Town full = established();
		storage.setDirty(false);
		assertEquals(List.of(), storage.expire(DEADLINE - 1, 3));
		assertFalse(storage.isDirty());

		assertEquals(List.of(small), storage.expire(DEADLINE, 3));
		assertTrue(storage.isDirty());
		assertEquals(Optional.empty(), storage.byName("Small"));
		assertSame(full, storage.byName("Alpha").orElseThrow());
	}

	@Test
	void aLoweredMinimumEstablishesTheTownAtTheDeadline() {
		Town town = town("Alpha", OWNER, "Owner");
		storage.add(town, ALEX, "Alex", DEFAULTS);
		assertEquals(List.of(), storage.expire(DEADLINE, 2));
		assertEquals(Optional.empty(), town.deadline());
		assertSame(town, storage.byName("Alpha").orElseThrow());
	}

	@Test
	void removalDoesNotRestartTheHour() {
		Town town = established();
		assertEquals(RemoveResult.REMOVED, storage.remove(town, "ALEX"));
		assertEquals(RemoveResult.REMOVED, storage.remove(town, "Pat"));
		assertEquals(Map.of(OWNER, "Owner"), town.members());
		assertEquals(Optional.empty(), town.deadline());
		assertEquals(List.of(), storage.expire(Long.MAX_VALUE, 3));
		assertEquals(Optional.empty(), storage.byMember(ALEX));
	}

	@Test
	void theMaximumCountsTheOwner() {
		Town town = town("Alpha", OWNER, "Owner");
		for (int number = 2; number <= 10; number++) {
			assertEquals(AddResult.ADDED, storage.add(town, player(number), "Player" + number, DEFAULTS));
		}
		assertEquals(AddResult.FULL, storage.add(town, player(11), "Player11", DEFAULTS));
		assertEquals(10, town.members().size());
	}

	@Test
	void theOwnerAndStrangersCannotBeRemoved() {
		Town town = established();
		storage.setDirty(false);
		assertEquals(RemoveResult.IS_OWNER, storage.remove(town, "owner"));
		assertEquals(RemoveResult.NOT_A_MEMBER, storage.remove(town, "Steve"));
		assertFalse(storage.isDirty());
		assertEquals(3, town.members().size());
	}

	@Test
	void aMemberSharingTheOwnersStoredNameCanBeRemoved() {
		Town town = town("Alpha", OWNER, "Owner");
		storage.add(town, ALEX, "Owner", DEFAULTS);
		assertEquals(RemoveResult.REMOVED, storage.remove(town, "Owner"));
		assertEquals(Map.of(OWNER, "Owner"), town.members());
	}

	@Test
	void aStaleDisbandLeavesTheNewTownAlone() {
		Town old = town("Alpha", OWNER, "Owner");
		assertTrue(storage.disband(old));
		Town replacement = town("alpha", OWNER, "Owner");
		storage.setDirty(false);
		assertFalse(storage.disband(old));
		assertFalse(storage.isDirty());
		assertSame(replacement, storage.byOwner(OWNER).orElseThrow());
	}

	@Test
	void savingKeepsMembersAndDeadlines() {
		established();
		town("Beta", player(10), "Ten");
		TownStorage loaded = TownStorage.CODEC.parse(JsonOps.INSTANCE, save()).getOrThrow();
		Town alpha = loaded.byName("alpha").orElseThrow();
		assertEquals("Alpha", alpha.name());
		assertEquals(OWNER, alpha.owner());
		assertEquals(Map.of(OWNER, "Owner", ALEX, "Alex", PAT, "Pat"), alpha.members());
		assertEquals(Optional.empty(), alpha.deadline());
		assertEquals(Optional.of(DEADLINE), loaded.byOwner(player(10)).orElseThrow().deadline());
		assertEquals(AddResult.ADDED, loaded.add(alpha, player(4), "Steve", DEFAULTS));
	}

	@Test
	void oneUnreadableTownMakesTheWholeFileUnreadable() {
		established();
		town("Beta", player(10), "Ten");
		JsonElement saved = save();
		JsonObject beta = saved.getAsJsonObject().getAsJsonArray("towns").get(1).getAsJsonObject();
		beta.addProperty("owner", "nobody");
		assertEquals(Optional.empty(), TownStorage.CODEC.parse(JsonOps.INSTANCE, saved).resultOrPartial());
	}

	@Test
	void membersCanLeaveButTheOwnerCannot() {
		Town town = established();
		assertEquals(RemoveResult.REMOVED, storage.remove(town, ALEX));
		assertEquals(Map.of(OWNER, "Owner", PAT, "Pat"), town.members());
		assertEquals(RemoveResult.IS_OWNER, storage.remove(town, OWNER));
		assertEquals(CreateResult.CREATED, storage.create("Beta", ALEX, "Alex", NOW, DEFAULTS));
	}

	@Test
	void rejoiningMovesThePlayerBackToTheCurrentRoster() {
		Town town = established();
		storage.remove(town, ALEX);
		assertEquals(Map.of(ALEX, "Alex"), town.previousMembers());
		storage.add(town, ALEX, "NewName", DEFAULTS);
		assertTrue(town.previousMembers().isEmpty());
		assertEquals("NewName", town.members().get(ALEX));
	}

	@Test
	void reusedNamesKeepSeparateHistoriesAcrossSaves() {
		Town first = established();
		storage.remove(first, "Pat");
		storage.disband(first);
		Town second = town("alpha", PAT, "Pat");
		assertEquals(List.of(second), storage.expire(DEADLINE, 3));
		town("Alpha", ALEX, "Alex");

		TownStorage loaded = TownStorage.CODEC.parse(JsonOps.INSTANCE, save()).getOrThrow();
		assertEquals(2, loaded.disbanded().size());
		Town archived = loaded.disbanded().getFirst();
		assertEquals(OWNER, archived.owner());
		assertEquals(Map.of(OWNER, "Owner", ALEX, "Alex"), archived.members());
		assertEquals(Map.of(PAT, "Pat"), archived.previousMembers());
		assertEquals(PAT, loaded.disbanded().getLast().owner());
		assertTrue(loaded.byMember(PAT).isEmpty());
		assertEquals(ALEX, loaded.byName("alpha").orElseThrow().owner());
	}

	@Test
	void formingCacheTracksDeadlinesAcrossLifecycleAndReload() {
		assertFalse(storage.hasForming());
		Town first = town("First", OWNER, "Owner");
		assertTrue(storage.hasForming());
		assertEquals(DEADLINE, storage.earliestDeadline());
		assertEquals(List.of(), storage.expire(DEADLINE - 1, 3));

		storage.add(first, ALEX, "Alex", DEFAULTS);
		storage.add(first, PAT, "Pat", DEFAULTS);
		assertFalse(storage.hasForming(), "established town clears forming flag");

		Town second = town("Second", player(10), "Ten");
		assertTrue(storage.hasForming());
		TownStorage loaded = TownStorage.CODEC.parse(JsonOps.INSTANCE, save()).getOrThrow();
		assertTrue(loaded.hasForming());
		assertEquals(DEADLINE, loaded.earliestDeadline());
		assertEquals(List.of(second), storage.expire(DEADLINE, 3));
		assertFalse(storage.hasForming());
	}

	private JsonElement save() {
		return TownStorage.CODEC.encodeStart(JsonOps.INSTANCE, storage).getOrThrow();
	}
}
