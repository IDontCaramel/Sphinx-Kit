package net.caramel.sk.modules.soulbook;

import com.mojang.serialization.Codec;
import net.caramel.sk.SphinxKit;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** The players being burnt or drowned by a soulbook, saved with the world so a curse outlives logouts and restarts. */
public final class SoulCurses extends SavedData {
	static final Codec<SoulCurses> CODEC = Codec.unboundedMap(UUIDUtil.STRING_CODEC, SoulCurse.CODEC)
			.xmap(SoulCurses::new, curses -> curses.active);
	private static final SavedDataType<SoulCurses> TYPE = new SavedDataType<>(
			Identifier.fromNamespaceAndPath(SphinxKit.MOD_ID, "soul_curses"), () -> new SoulCurses(Map.of()), CODEC, null);

	/** One below vanilla's 20, the only count at which vanilla deals its own burning damage. */
	private static final int FLAME_TICKS = 19;
	/** Vanilla's air count at which a drowning player is hurt. */
	private static final int OUT_OF_AIR = -20;
	private static final byte DROWN_PARTICLES_EVENT = 67;

	private final Map<UUID, SoulCurse> active;

	SoulCurses(Map<UUID, SoulCurse> active) {
		this.active = new HashMap<>(active);
	}

	public static SoulCurses get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	public boolean isCursed(UUID player) {
		return active.containsKey(player);
	}

	int size() {
		return active.size();
	}

	/** False when {@code owner} is null, meaning unavailable, or already cursed. The book must then not be used up. */
	boolean start(ServerPlayer owner, SoulCurse.Kind kind, Optional<String> thrower) {
		if (owner == null || isCursed(owner.getUUID())) return false;
		active.put(owner.getUUID(), new SoulCurse(kind, thrower, kind == SoulCurse.Kind.DROWN ? owner.getAirSupply() : 0));
		setDirty();
		return true;
	}

	void lift(UUID player) {
		if (active.remove(player) != null) setDirty();
	}

	void tick(MinecraftServer server) {
		// A death lifts the curse while this loop runs.
		for (UUID id : List.copyOf(active.keySet())) {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player == null || !player.isAlive() || player.isCreative() || player.isSpectator()) continue;
			SoulCurse curse = active.get(id);
			if (player.hasEffect(curse.kind().protection)) {
				if (curse.kind() == SoulCurse.Kind.DROWN) catchBreath(player, curse);
				continue;
			}
			switch (curse.kind()) {
				case BURN -> burn(player, curse);
				case DROWN -> drown(player, curse);
			}
		}
	}

	private static void burn(ServerPlayer player, SoulCurse curse) {
		player.setRemainingFireTicks(FLAME_TICKS);
		if (player.tickCount % 20 == 0) hurt(player, curse);
	}

	/** Follows vanilla's refill, so drowning resumes from the air the player has when the protection ends. */
	private void catchBreath(ServerPlayer player, SoulCurse curse) {
		if (curse.air() == player.getAirSupply()) return;
		active.put(player.getUUID(), curse.withAir(player.getAirSupply()));
		setDirty();
	}

	private void drown(ServerPlayer player, SoulCurse curse) {
		int air = curse.air() - 1;
		boolean outOfAir = air <= OUT_OF_AIR;
		if (outOfAir) air = 0;
		active.put(player.getUUID(), curse.withAir(air));
		setDirty();
		// Overwrites vanilla's refill on land. Never below 0, so vanilla does not deal its own drowning damage too.
		player.setAirSupply(Math.max(air, 0));
		if (outOfAir) {
			player.level().broadcastEntityEvent(player, DROWN_PARTICLES_EVENT);
			hurt(player, curse);
		}
	}

	private static void hurt(ServerPlayer player, SoulCurse curse) {
		player.hurtServer(player.level(), SoulDamageSource.of(player.level(), curse), curse.kind().damagePerSecond);
	}
}
