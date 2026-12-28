package net.caramel.sk.modules.lockout;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.caramel.sk.SphinxKit;
import net.caramel.sk.core.SavedDataFiles;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Locks and bypasses belong to the world. The whitelist is independent of vanilla login permissions. */
final class LockoutStorage extends SavedData {
	static final Codec<LockoutStorage> CODEC = SavedDataFiles.strict(RecordCodecBuilder.create(instance -> instance.group(
			Level.RESOURCE_KEY_CODEC.listOf().fieldOf("locked").forGetter(data -> List.copyOf(data.locked)),
			UUIDUtil.STRING_CODEC.listOf().fieldOf("whitelist").forGetter(data -> List.copyOf(data.whitelist))
	).apply(instance, LockoutStorage::new)));
	static final SavedDataType<LockoutStorage> TYPE = new SavedDataType<>(
			Identifier.fromNamespaceAndPath(SphinxKit.MOD_ID, "lockout"), LockoutStorage::new, CODEC, null);

	private final Set<ResourceKey<Level>> locked;
	private final Set<UUID> whitelist;

	LockoutStorage() {
		this(List.of(), List.of());
	}

	private LockoutStorage(List<ResourceKey<Level>> locked, List<UUID> whitelist) {
		this.locked = new HashSet<>(locked);
		this.whitelist = new HashSet<>(whitelist);
	}

	static LockoutStorage get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	boolean setLocked(ResourceKey<Level> dimension, boolean lock) {
		boolean changed = lock ? locked.add(dimension) : locked.remove(dimension);
		if (changed) setDirty();
		return changed;
	}

	boolean setWhitelisted(UUID player, boolean add) {
		boolean changed = add ? whitelist.add(player) : whitelist.remove(player);
		if (changed) setDirty();
		return changed;
	}

	boolean hasAnyLocked() {
		return !locked.isEmpty();
	}

	boolean isLocked(ResourceKey<Level> dimension) {
		return !locked.isEmpty() && locked.contains(dimension);
	}

	boolean bypasses(UUID player) {
		return whitelist.contains(player);
	}

	int whitelistSize() {
		return whitelist.size();
	}
}
