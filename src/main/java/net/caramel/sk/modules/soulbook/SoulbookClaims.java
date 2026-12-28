package net.caramel.sk.modules.soulbook;

import com.mojang.serialization.Codec;
import net.caramel.sk.SphinxKit;
import net.caramel.sk.core.SavedDataFiles;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** The one working soulbook of each signer, by the id recorded on the book. Any other book of theirs is an ordinary one. */
public final class SoulbookClaims extends SavedData {
	static final Codec<SoulbookClaims> CODEC = SavedDataFiles.strict(Codec.unboundedMap(UUIDUtil.STRING_CODEC, UUIDUtil.STRING_CODEC)
			.xmap(SoulbookClaims::new, claims -> claims.bookBySigner));
	static final SavedDataType<SoulbookClaims> TYPE = new SavedDataType<>(
			Identifier.fromNamespaceAndPath(SphinxKit.MOD_ID, "soulbook_claims"), () -> new SoulbookClaims(Map.of()), CODEC, null);

	private static volatile MinecraftServer cachedServer;
	private static volatile SoulbookClaims cachedInstance;

	private final Map<UUID, UUID> bookBySigner;
	private int version = 1;

	SoulbookClaims(Map<UUID, UUID> bookBySigner) {
		this.bookBySigner = new HashMap<>(bookBySigner);
	}

	public static SoulbookClaims get(MinecraftServer server) {
		if (server == cachedServer && cachedInstance != null) return cachedInstance;
		SoulbookClaims claims = server.getDataStorage().computeIfAbsent(TYPE);
		cachedServer = server;
		cachedInstance = claims;
		return claims;
	}

	static void clearCache() {
		cachedServer = null;
		cachedInstance = null;
	}

	public int version() {
		return version;
	}

	public boolean hasBook(UUID signer) {
		return bookBySigner.containsKey(signer);
	}

	public boolean isCurrent(ItemStack stack) {
		if (bookBySigner.isEmpty() || !stack.is(Items.WRITTEN_BOOK)) return false;
		Optional<UUID> signer = Soulbooks.recordedOwner(stack);
		if (signer.isEmpty()) return false;
		UUID claimed = bookBySigner.get(signer.get());
		if (claimed == null) return false;
		Optional<UUID> id = Soulbooks.recordedId(stack);
		return id.isPresent() && claimed.equals(id.get());
	}

	/** Makes {@code book} the signer's working soulbook. False, changing nothing, when they already have one. */
	public boolean claim(UUID signer, UUID book) {
		if (bookBySigner.putIfAbsent(signer, book) != null) return false;
		version++;
		setDirty();
		return true;
	}

	/** Lets the signer make a new soulbook. Their current one stops working. */
	public boolean release(UUID signer) {
		if (bookBySigner.remove(signer) == null) return false;
		version++;
		setDirty();
		return true;
	}

	/** Call when a book is gone for good. Does nothing unless it was its signer's working soulbook. */
	void releaseDestroyed(ItemStack stack) {
		if (bookBySigner.isEmpty() || !stack.is(Items.WRITTEN_BOOK)) return;
		if (isCurrent(stack)) release(Soulbooks.recordedOwner(stack).orElseThrow());
	}
}
