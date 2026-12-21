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

	/** Towns by lowercase name. */
	private final Map<String, Town> towns = new LinkedHashMap<>();

	private final List<Town> disbanded = new ArrayList<>();

	TownStorage() {
	}

	private TownStorage(List<Town> saved, List<Town> disbanded) {
		this.disbanded.addAll(disbanded);
		saved.forEach(town -> towns.put(key(town.name()), town));
	}

	static TownStorage get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	/** The saved towns, without creating an empty file when the world has none. */
	public static Optional<TownStorage> find(MinecraftServer server) {
		return Optional.ofNullable(server.getDataStorage().get(TYPE));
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
		return towns.values().stream().filter(town -> town.owner().equals(id)).findFirst();
	}

	Optional<Town> byMember(UUID id) {
		return towns.values().stream().filter(town -> town.members().containsKey(id)).findFirst();
	}

	CreateResult create(String name, UUID ownerId, String ownerName, long now, TownsSettings settings) {
		if (towns.containsKey(key(name))) return CreateResult.NAME_TAKEN;
		if (byMember(ownerId).isPresent()) return CreateResult.ALREADY_IN_TOWN;
		Optional<Long> deadline = settings.minPlayers() > 1 ? Optional.of(now + FORMING_MILLIS) : Optional.empty();
		towns.put(key(name), new Town(name, ownerId, Map.of(ownerId, ownerName), deadline));
		setDirty();
		return CreateResult.CREATED;
	}

	/** Reaching the minimum establishes the town for good, whoever leaves later. */
	AddResult add(Town town, UUID id, String playerName, TownsSettings settings) {
		if (byMember(id).isPresent()) return AddResult.ALREADY_IN_TOWN;
		if (town.members().size() >= settings.maxPlayers()) return AddResult.FULL;
		town.addMember(id, playerName);
		if (town.members().size() >= settings.minPlayers()) town.establish();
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
		setDirty();
		return RemoveResult.REMOVED;
	}

	/** False when this town is already gone, even if another one has taken its name. */
	boolean disband(Town town) {
		if (!towns.remove(key(town.name()), town)) return false;
		town.establish(); // The formation deadline no longer applies.
		disbanded.add(town);
		setDirty();
		return true;
	}

	/**
	 * Settles the forming towns whose hour is over and returns those it disbanded. A town can have enough
	 * players here when the minimum was lowered after its last player joined.
	 */
	List<Town> expire(long now, int minPlayers) {
		List<Town> due = towns.values().stream().filter(town -> town.deadline().isPresent() && town.deadline().get() <= now).toList();
		List<Town> disbanded = new ArrayList<>();
		for (Town town : due) {
			if (town.members().size() >= minPlayers) {
				town.establish();
				setDirty();
			} else if (disband(town)) {
				disbanded.add(town);
			}
		}
		return disbanded;
	}

	private static String key(String name) {
		return name.toLowerCase(Locale.ROOT);
	}
}
