package net.caramel.sk.modules.towns;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.UUIDUtil;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** One town. Only {@link TownStorage} changes it, so every change is saved. */
public final class Town {
	private static final Codec<Map<UUID, String>> MEMBERS = Codec.unboundedMap(UUIDUtil.STRING_CODEC, Codec.STRING);
	static final Codec<Town> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			Codec.STRING.fieldOf("name").forGetter(Town::name),
			UUIDUtil.STRING_CODEC.fieldOf("owner").forGetter(Town::owner),
			MEMBERS.fieldOf("members").forGetter(Town::members),
			Codec.LONG.optionalFieldOf("deadline").forGetter(Town::deadline),
			MEMBERS.optionalFieldOf("previousMembers", Map.of()).forGetter(Town::previousMembers)
	).apply(instance, Town::new));

	private final String name;
	private final UUID owner;
	private final Map<UUID, String> members;
	private final Map<UUID, String> previousMembers;
	private Optional<Long> deadline;

	Town(String name, UUID owner, Map<UUID, String> members, Optional<Long> deadline) {
		this(name, owner, members, deadline, Map.of());
	}

	private Town(String name, UUID owner, Map<UUID, String> members, Optional<Long> deadline, Map<UUID, String> previousMembers) {
		this.previousMembers = new LinkedHashMap<>(previousMembers);
		this.name = name;
		this.owner = owner;
		this.members = new LinkedHashMap<>(members);
		this.deadline = deadline;
	}

	public String name() {
		return name;
	}

	public UUID owner() {
		return owner;
	}

	/** Every member including the owner, with the name each had when added. */
	public Map<UUID, String> members() {
		return Collections.unmodifiableMap(members);
	}

	Map<UUID, String> previousMembers() {
		return Collections.unmodifiableMap(previousMembers);
	}

	/** When a forming town is disbanded, in epoch milliseconds. Empty once the town is established. */
	public Optional<Long> deadline() {
		return deadline;
	}

	/**
	 * The member stored under {@code playerName}, ignoring case. Two members can share a stored name after a
	 * rename, and the owner cannot be removed, so anyone else goes first.
	 */
	Optional<UUID> findMember(String playerName) {
		Optional<UUID> found = Optional.empty();
		for (Map.Entry<UUID, String> member : members.entrySet()) {
			if (!member.getValue().equalsIgnoreCase(playerName)) continue;
			found = Optional.of(member.getKey());
			if (!member.getKey().equals(owner)) return found;
		}
		return found;
	}

	void addMember(UUID id, String playerName) {
		previousMembers.remove(id);
		members.put(id, playerName);
	}

	void removeMember(UUID id) {
		previousMembers.put(id, members.remove(id));
	}

	void establish() {
		deadline = Optional.empty();
	}
}
