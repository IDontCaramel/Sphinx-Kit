package net.caramel.sk.modules.locksmith;

import com.mojang.serialization.DataResult;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class ShopStorage extends SavedData {
	static final SavedDataType<ShopStorage> TYPE = new SavedDataType<>(
			LocksmithModule.dataId("shops"),
			ShopStorage::new,
			CompoundTag.CODEC.comapFlatMap(ShopStorage::fromNbt, ShopStorage::writeNbt),
			null
	);
	private static final String SHOPS = "Shops";
	private static final String WORLD = "World";
	private static final String POS = "Pos";
	private static final String OWNER = "Owner";
	private static final String PRICE_ITEM = "PriceItem";
	private static final String PRICE_AMOUNT = "PriceAmount";

	private static volatile MinecraftServer cachedServer;
	private static volatile ShopStorage cachedInstance;
	private static volatile boolean cachedMissing;

	private final Map<ResourceKey<Level>, Long2ObjectOpenHashMap<ShopRecord>> shops = new IdentityHashMap<>();
	/**
	 * Records that could not be read, for example ones naming an item from a removed mod, written back as
	 * they were. Those with a readable position keep their chest protected.
	 */
	private final Map<ResourceKey<Level>, Long2ObjectOpenHashMap<CompoundTag>> unreadableAt = new IdentityHashMap<>();
	private final List<CompoundTag> unreadableElsewhere = new ArrayList<>();
	private int shopCount;
	private int unreadableCount;

	public static ShopStorage get(ServerLevel world) {
		return get(world.getServer());
	}

	public static ShopStorage get(MinecraftServer server) {
		if (server == cachedServer && cachedInstance != null) return cachedInstance;
		ShopStorage storage = server.getDataStorage().computeIfAbsent(TYPE);
		cachedServer = server;
		cachedInstance = storage;
		cachedMissing = false;
		return storage;
	}

	/** The saved shops, without creating an empty file when the world has none. */
	static Optional<ShopStorage> find(MinecraftServer server) {
		return Optional.ofNullable(findDirect(server));
	}

	static ShopStorage findDirect(MinecraftServer server) {
		if (server == cachedServer) {
			if (cachedMissing) return null;
			if (cachedInstance != null) return cachedInstance;
		}
		ShopStorage storage = server.getDataStorage().get(TYPE);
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

	private static DataResult<ShopStorage> fromNbt(CompoundTag nbt) {
		return SavedRecords.list(nbt, SHOPS).map(records -> {
			ShopStorage storage = new ShopStorage();
			for (CompoundTag tag : records) {
				readRecord(tag).ifPresentOrElse(record -> {
					var dim = storage.shops.computeIfAbsent(record.worldKey(), ignored -> new Long2ObjectOpenHashMap<>());
					if (dim.put(record.pos().asLong(), record) == null) storage.shopCount++;
				}, () -> {
					LocksmithModule.LOGGER.warn("Keeping an unreadable shop record unchanged: {}", tag);
					Optional<ResourceKey<Level>> world = tag.read(WORLD, Level.RESOURCE_KEY_CODEC);
					Optional<Long> pos = tag.getLong(POS);
					if (world.isPresent() && pos.isPresent()) {
						var dim = storage.unreadableAt.computeIfAbsent(world.get(), ignored -> new Long2ObjectOpenHashMap<>());
						if (dim.put(pos.get().longValue(), tag.copy()) == null) storage.unreadableCount++;
					} else {
						storage.unreadableElsewhere.add(tag.copy());
					}
				});
			}
			return storage;
		});
	}

	public boolean isEmpty() {
		return shopCount == 0 && unreadableCount == 0;
	}

	boolean hasUnreadable() {
		return unreadableCount > 0;
	}

	/**
	 * Whether a chest belongs to a shop this version cannot read. Only its owner may open it, so its
	 * stock stays safe until the shop can be read again.
	 */
	public Optional<Optional<UUID>> unreadableShopOwner(ResourceKey<Level> worldKey, BlockPos pos) {
		if (unreadableCount == 0) return Optional.empty();
		Long2ObjectOpenHashMap<CompoundTag> dim = unreadableAt.get(worldKey);
		if (dim == null) return Optional.empty();
		CompoundTag tag = dim.get(pos.asLong());
		return tag == null ? Optional.empty() : Optional.of(tag.read(OWNER, UUIDUtil.CODEC));
	}

	public Optional<ShopRecord> getShop(ResourceKey<Level> worldKey, BlockPos pos) {
		return Optional.ofNullable(getShopDirect(worldKey, pos));
	}

	ShopRecord getShopDirect(ResourceKey<Level> worldKey, BlockPos pos) {
		if (shopCount == 0) return null;
		Long2ObjectOpenHashMap<ShopRecord> dim = shops.get(worldKey);
		return dim == null ? null : dim.get(pos.asLong());
	}

	public int size() {
		return shopCount;
	}

	public void putShop(ShopRecord record) {
		long posLong = record.pos().asLong();
		if (unreadableCount > 0) {
			Long2ObjectOpenHashMap<CompoundTag> unread = unreadableAt.get(record.worldKey());
			if (unread != null && unread.remove(posLong) != null) {
				unreadableCount--;
				LocksmithModule.LOGGER.warn("A new shop at {} replaces an unreadable shop record", record.pos());
			}
		}
		var dim = shops.computeIfAbsent(record.worldKey(), ignored -> new Long2ObjectOpenHashMap<>());
		if (dim.put(posLong, record) == null) shopCount++;
		setDirty();
	}

	public void removeShop(ResourceKey<Level> worldKey, BlockPos pos) {
		if (shopCount == 0 && unreadableCount == 0) return;
		long posLong = pos.asLong();
		boolean removed = false;
		if (shopCount > 0) {
			Long2ObjectOpenHashMap<ShopRecord> dim = shops.get(worldKey);
			if (dim != null && dim.remove(posLong) != null) {
				shopCount--;
				removed = true;
			}
		}
		if (unreadableCount > 0) {
			Long2ObjectOpenHashMap<CompoundTag> unread = unreadableAt.get(worldKey);
			if (unread != null && unread.remove(posLong) != null) {
				unreadableCount--;
				removed = true;
			}
		}
		if (removed) setDirty();
	}

	private CompoundTag writeNbt() {
		ListTag list = new ListTag();
		for (Long2ObjectOpenHashMap<ShopRecord> dim : shops.values()) {
			for (ShopRecord record : dim.values()) {
				list.add(writeRecord(record));
			}
		}
		CompoundTag nbt = new CompoundTag();
		for (Long2ObjectOpenHashMap<CompoundTag> dim : unreadableAt.values()) {
			for (CompoundTag tag : dim.values()) {
				list.add(tag.copy());
			}
		}
		unreadableElsewhere.forEach(tag -> list.add(tag.copy()));
		nbt.put(SHOPS, list);
		return nbt;
	}

	private static CompoundTag writeRecord(ShopRecord record) {
		CompoundTag nbt = new CompoundTag();
		nbt.store(WORLD, Level.RESOURCE_KEY_CODEC, record.worldKey());
		nbt.putLong(POS, record.pos().asLong());
		nbt.store(OWNER, UUIDUtil.CODEC, record.ownerUuid());
		nbt.store(PRICE_ITEM, BuiltInRegistries.ITEM.byNameCodec(), record.priceItem());
		nbt.putInt(PRICE_AMOUNT, record.priceAmount());
		return nbt;
	}

	private static Optional<ShopRecord> readRecord(CompoundTag nbt) {
		Optional<ResourceKey<Level>> worldKey = nbt.read(WORLD, Level.RESOURCE_KEY_CODEC);
		Optional<Long> pos = nbt.getLong(POS);
		Optional<UUID> ownerUuid = nbt.read(OWNER, UUIDUtil.CODEC);
		Optional<Item> priceItem = nbt.read(PRICE_ITEM, BuiltInRegistries.ITEM.byNameCodec());
		Optional<Integer> priceAmount = nbt.getInt(PRICE_AMOUNT).filter(amount -> amount >= 1 && amount <= 64);
		if (worldKey.isEmpty() || pos.isEmpty() || ownerUuid.isEmpty() || priceItem.isEmpty() || priceAmount.isEmpty()) {
			return Optional.empty();
		}

		return Optional.of(new ShopRecord(ownerUuid.get(), worldKey.get(), BlockPos.of(pos.get()), priceItem.get(), priceAmount.get()));
	}
}
