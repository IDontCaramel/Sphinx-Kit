package net.caramel.sphinx.modules.locksmith;

import com.mojang.serialization.DataResult;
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
import java.util.HashMap;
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

	private final Map<Key, ShopRecord> shops = new HashMap<>();
	/**
	 * Records that could not be read, for example ones naming an item from a removed mod, written back as
	 * they were. Those with a readable position keep their chest protected.
	 */
	private final Map<Key, CompoundTag> unreadableAt = new HashMap<>();
	private final List<CompoundTag> unreadableElsewhere = new ArrayList<>();

	public static ShopStorage get(ServerLevel world) {
		return get(world.getServer());
	}

	public static ShopStorage get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	/** The saved shops, without creating an empty file when the world has none. */
	static Optional<ShopStorage> find(MinecraftServer server) {
		return Optional.ofNullable(server.getDataStorage().get(TYPE));
	}

	private static DataResult<ShopStorage> fromNbt(CompoundTag nbt) {
		return SavedRecords.list(nbt, SHOPS).map(records -> {
			ShopStorage storage = new ShopStorage();
			for (CompoundTag tag : records) {
				readRecord(tag).ifPresentOrElse(record -> storage.shops.put(Key.of(record.worldKey(), record.pos()), record), () -> {
					LocksmithModule.LOGGER.warn("Keeping an unreadable shop record unchanged: {}", tag);
					Optional<ResourceKey<Level>> world = tag.read(WORLD, Level.RESOURCE_KEY_CODEC);
					Optional<Long> pos = tag.getLong(POS);
					if (world.isPresent() && pos.isPresent()) {
						storage.unreadableAt.put(Key.of(world.get(), BlockPos.of(pos.get())), tag.copy());
					} else {
						storage.unreadableElsewhere.add(tag.copy());
					}
				});
			}
			return storage;
		});
	}

	/**
	 * Whether a chest belongs to a shop this version cannot read. Only its owner may open it, so its
	 * stock stays safe until the shop can be read again.
	 */
	public Optional<Optional<UUID>> unreadableShopOwner(ResourceKey<Level> worldKey, BlockPos pos) {
		CompoundTag tag = unreadableAt.get(Key.of(worldKey, pos));
		return tag == null ? Optional.empty() : Optional.of(tag.read(OWNER, UUIDUtil.CODEC));
	}

	public Optional<ShopRecord> getShop(ResourceKey<Level> worldKey, BlockPos pos) {
		return Optional.ofNullable(shops.get(Key.of(worldKey, pos)));
	}

	public int size() {
		return shops.size();
	}

	public void putShop(ShopRecord record) {
		Key key = Key.of(record.worldKey(), record.pos());
		if (unreadableAt.remove(key) != null) {
			LocksmithModule.LOGGER.warn("A new shop at {} replaces an unreadable shop record", record.pos());
		}
		shops.put(key, record);
		setDirty();
	}

	public void removeShop(ResourceKey<Level> worldKey, BlockPos pos) {
		Key key = Key.of(worldKey, pos);
		boolean removed = shops.remove(key) != null;
		if (unreadableAt.remove(key) != null) removed = true;
		if (removed) setDirty();
	}

	private CompoundTag writeNbt() {
		ListTag list = new ListTag();
		for (ShopRecord record : shops.values()) {
			list.add(writeRecord(record));
		}
		CompoundTag nbt = new CompoundTag();
		unreadableAt.values().forEach(tag -> list.add(tag.copy()));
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

	private record Key(ResourceKey<Level> worldKey, BlockPos pos) {
		static Key of(ResourceKey<Level> worldKey, BlockPos pos) {
			return new Key(worldKey, pos.immutable());
		}
	}
}
