package net.caramel.sk.modules.towns;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.caramel.sk.core.SavedDataFiles;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** The world's towns and the rules for changing them. A player is in at most one town. */
public final class TownStorage extends SavedData {
	/** Wall-clock time, so it keeps running while the server is off. */
	private static final long FORMING_MILLIS = 60 * 60 * 1000;

	static final Codec<TownStorage> CODEC = SavedDataFiles.strict(RecordCodecBuilder.create(instance -> instance.group(
			Town.CODEC.listOf().fieldOf("towns").forGetter(storage -> List.copyOf(storage.towns.values())),
			Town.CODEC.listOf().optionalFieldOf("disbanded", List.of()).forGetter(TownStorage::disbanded)
	).apply(instance, TownStorage::new)));

	static final SavedDataType<TownStorage> TYPE = new SavedDataType<>(
			Identifier.fromNamespaceAndPath("sphinx-kit", "towns"),
			TownStorage::new,
			CODEC,
			null
	);

	enum CreateResult { CREATED, NAME_TAKEN, ALREADY_IN_TOWN }

	enum AddResult { ADDED, ALREADY_IN_TOWN, FULL }

	enum RemoveResult { REMOVED, NOT_A_MEMBER, IS_OWNER }

	private static volatile MinecraftServer cachedServer;
	private static volatile TownStorage cachedInstance;
	private static volatile boolean cachedMissing;

	/** Towns by lowercase name. */
	private final Map<String, Town> towns = new LinkedHashMap<>();
	private final Map<UUID, Town> byMember = new HashMap<>();
	private final Map<UUID, Town> byOwner = new HashMap<>();

	private final List<Town> disbanded = new ArrayList<>();
	private int formingCount;
	private long earliestDeadline = Long.MAX_VALUE;

	TownStorage() {
	}

	private TownStorage(List<Town> saved, List<Town> disbanded) {
		this.disbanded.addAll(disbanded);
		for (Town town : saved) {
			towns.put(key(town.name()), town);
			byOwner.put(town.owner(), town);
			for (UUID member : town.members().keySet()) byMember.put(member, town);
		}
		recomputeForming();
	}

	static TownStorage get(MinecraftServer server) {
		if (server == cachedServer && cachedInstance != null) return cachedInstance;
		TownStorage storage = server.getDataStorage().computeIfAbsent(TYPE);
		cachedServer = server;
		cachedInstance = storage;
		cachedMissing = false;
		return storage;
	}

	/** The saved towns, without creating an empty file when the world has none. */
	public static Optional<TownStorage> find(MinecraftServer server) {
		return Optional.ofNullable(findDirect(server));
	}

	static TownStorage findDirect(MinecraftServer server) {
		if (server == cachedServer) {
			if (cachedMissing) return null;
			if (cachedInstance != null) return cachedInstance;
		}
		TownStorage storage = server.getDataStorage().get(TYPE);
		cachedServer = server;
		cachedInstance = storage;
		cachedMissing = storage == null;
		return storage;
	}

	static void clearCache() {
		cachedServer = null;
		cachedInstance = null;
		cachedMissing = false;
	}

	boolean hasForming() {
		return formingCount > 0;
	}

	long earliestDeadline() {
		return earliestDeadline;
	}

	public Collection<Town> towns() {
		return Collections.unmodifiableCollection(towns.values());
	}

	/** Final rosters in disbandment order. A name can be reused. */
	List<Town> disbanded() {
		return Collections.unmodifiableList(disbanded);
	}

	public Optional<Town> byName(String name) {
		return Optional.ofNullable(towns.get(key(name)));
	}

	Optional<Town> byOwner(UUID id) {
		return Optional.ofNullable(byOwner.get(id));
	}

	Optional<Town> byMember(UUID id) {
		return Optional.ofNullable(byMember.get(id));
	}

	CreateResult create(String name, UUID ownerId, String ownerName, long now, TownsSettings settings) {
		if (towns.containsKey(key(name))) return CreateResult.NAME_TAKEN;
		if (byMember.containsKey(ownerId)) return CreateResult.ALREADY_IN_TOWN;
		Optional<Long> deadline = settings.minPlayers() > 1 ? Optional.of(now + FORMING_MILLIS) : Optional.empty();
		Town town = new Town(name, ownerId, Map.of(ownerId, ownerName), deadline);
		towns.put(key(name), town);
		byOwner.put(ownerId, town);
		byMember.put(ownerId, town);
		if (deadline.isPresent()) {
			formingCount++;
			earliestDeadline = Math.min(earliestDeadline, deadline.get());
		}
		setDirty();
		return CreateResult.CREATED;
	}

	/** Reaching the minimum establishes the town for good, whoever leaves later. */
	AddResult add(Town town, UUID id, String playerName, TownsSettings settings) {
		if (byMember.containsKey(id)) return AddResult.ALREADY_IN_TOWN;
		if (town.members().size() >= settings.maxPlayers()) return AddResult.FULL;
		town.addMember(id, playerName);
		byMember.put(id, town);
		if (town.deadline().isPresent() && town.members().size() >= settings.minPlayers()) {
			town.establish();
			recomputeForming();
		}
		setDirty();
		return AddResult.ADDED;
	}

	/** Removes by stored name, so it works for players who are offline. */
	RemoveResult remove(Town town, String playerName) {
		return town.findMember(playerName).map(member -> remove(town, member)).orElse(RemoveResult.NOT_A_MEMBER);
	}

	/** Removes a player who is in {@code town}. */
	RemoveResult remove(Town town, UUID member) {
		if (!town.members().containsKey(member)) return RemoveResult.NOT_A_MEMBER;
		if (member.equals(town.owner())) return RemoveResult.IS_OWNER;
		town.removeMember(member);
		byMember.remove(member);
		setDirty();
		return RemoveResult.REMOVED;
	}

	/** False when this town is already gone, even if another one has taken its name. */
	boolean disband(Town town) {
		if (!towns.remove(key(town.name()), town)) return false;
		boolean wasForming = town.deadline().isPresent();
		town.establish(); // The formation deadline no longer applies.
		byOwner.remove(town.owner(), town);
		for (UUID member : town.members().keySet()) byMember.remove(member, town);
		disbanded.add(town);
		if (wasForming) recomputeForming();
		setDirty();
		return true;
	}

	/**
	 * Settles the forming towns whose hour is over and returns those it disbanded. A town can have enough
	 * players here when the minimum was lowered after its last player joined.
	 */
	List<Town> expire(long now, int minPlayers) {
		if (formingCount == 0 || now < earliestDeadline) return List.of();
		List<Town> due = null;
		for (Town town : towns.values()) {
			Optional<Long> deadline = town.deadline();
			if (deadline.isPresent() && deadline.get() <= now) {
				if (due == null) due = new ArrayList<>(4);
				due.add(town);
			}
		}
		if (due == null) {
			recomputeForming();
			return List.of();
		}
		List<Town> disbandedNow = new ArrayList<>();
		for (Town town : due) {
			if (town.members().size() >= minPlayers) {
				town.establish();
				setDirty();
			} else if (disband(town)) {
				disbandedNow.add(town);
			}
		}
		recomputeForming();
		return disbandedNow;
	}

	private void recomputeForming() {
		int count = 0;
		long earliest = Long.MAX_VALUE;
		for (Town town : towns.values()) {
			Optional<Long> deadline = town.deadline();
			if (deadline.isPresent()) {
				count++;
				earliest = Math.min(earliest, deadline.get());
			}
		}
		formingCount = count;
		earliestDeadline = earliest;
	}

	private static String key(String name) {
		return name.toLowerCase(Locale.ROOT);
	}
}
