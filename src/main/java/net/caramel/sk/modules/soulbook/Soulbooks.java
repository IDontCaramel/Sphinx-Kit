package net.caramel.sk.modules.soulbook;

import net.caramel.sk.modules.soulbook.mixin.CustomDataAccessor;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.WrittenBookContent;

import java.util.Optional;
import java.util.UUID;

/** Which books are soulbooks, and whose soul each one holds. */
public final class Soulbooks {
	private static final String OWNER = "sphinx-kit:soulbook_owner";
	private static final String ID = "sphinx-kit:soulbook_id";

	private Soulbooks() {
	}

	/** Read-only view of {@code data}'s tag without deep-copying when mixins are active. Never mutate the result. */
	public static CompoundTag readOnlyTag(CustomData data) {
		return (Object) data instanceof CustomDataAccessor accessor ? accessor.sk$tag() : data.copyTag();
	}

	/** A signed book whose title or anvil name is "soulbook" or "soul book" in any case. */
	public static boolean isBound(ItemStack stack) {
		if (!stack.is(Items.WRITTEN_BOOK)) return false;
		String name = stack.getHoverName().getString().strip();
		return name.equalsIgnoreCase("soulbook") || name.equalsIgnoreCase("soul book");
	}

	/** Records {@code signer} on a soulbook, so the binding outlives a name change, and the id its claim is kept under. */
	public static void bind(ItemStack soulbook, UUID signer, UUID id) {
		CustomData.update(DataComponents.CUSTOM_DATA, soulbook, root -> {
			root.store(OWNER, UUIDUtil.CODEC, signer);
			root.store(ID, UUIDUtil.CODEC, id);
		});
	}

	static Optional<UUID> recordedOwner(ItemStack stack) {
		if (!stack.is(Items.WRITTEN_BOOK)) return Optional.empty();
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		if (data == null || data.isEmpty()) return Optional.empty();
		CompoundTag tag = readOnlyTag(data);
		return tag.contains(OWNER) ? tag.read(OWNER, UUIDUtil.CODEC) : Optional.empty();
	}

	/** Empty on ordinary books and on soulbooks from before each signer was limited to one. */
	public static Optional<UUID> recordedId(ItemStack stack) {
		if (!stack.is(Items.WRITTEN_BOOK)) return Optional.empty();
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		if (data == null || data.isEmpty()) return Optional.empty();
		CompoundTag tag = readOnlyTag(data);
		return tag.contains(ID) ? tag.read(ID, UUIDUtil.CODEC) : Optional.empty();
	}

	/** Fast check for whether a written book carries a soulbook id tag without decoding the UUID. */
	public static boolean hasRecordedId(ItemStack stack) {
		if (!stack.is(Items.WRITTEN_BOOK)) return false;
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		if (data == null || data.isEmpty()) return false;
		return readOnlyTag(data).contains(ID);
	}

	/** The recorded owner, or else the author, online or not. May ask Mojang about an author the server has not seen lately. */
	public static Optional<UUID> signer(MinecraftServer server, ItemStack soulbook) {
		return recordedOwner(soulbook).or(() -> {
			ServerPlayer online = server.getPlayerList().getPlayerByName(author(soulbook));
			return online != null ? Optional.of(online.getUUID()) : server.services().nameToIdCache().get(author(soulbook)).map(NameAndId::id);
		});
	}

	/**
	 * Whether a soulbook lying in the world has any power. A book without an id takes its signer's place if that is
	 * free. While its author is offline and not recorded there is nobody to check, so the book just waits.
	 */
	public static boolean isWorking(MinecraftServer server, ItemEntity entity) {
		ItemStack book = entity.getItem();
		SoulbookClaims claims = SoulbookClaims.get(server);
		if (recordedId(book).isPresent()) return claims.isCurrent(book);
		Optional<UUID> signer = recordedOwner(book)
				.or(() -> Optional.ofNullable(server.getPlayerList().getPlayerByName(author(book))).map(ServerPlayer::getUUID));
		if (signer.isEmpty()) return true;
		UUID id = UUID.randomUUID();
		if (!claims.claim(signer.get(), id)) return false;
		ItemStack claimed = book.copy();
		bind(claimed, signer.get(), id);
		entity.setItem(claimed);
		return true;
	}

	private static String author(ItemStack book) {
		return book.getOrDefault(DataComponents.WRITTEN_BOOK_CONTENT, WrittenBookContent.EMPTY).author();
	}

	/**
	 * The player a soulbook acts on, or null while they are offline or dead. On a book without a recorded owner
	 * its author's name decides.
	 */
	static ServerPlayer availableOwner(PlayerList players, ItemStack soulbook) {
		Optional<UUID> recorded = recordedOwner(soulbook);
		ServerPlayer owner = recorded.isPresent() ? players.getPlayer(recorded.get())
				: players.getPlayerByName(author(soulbook));
		return owner != null && owner.isAlive() ? owner : null;
	}
}
