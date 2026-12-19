package net.caramel.sk.modules.soulbook;

import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.WrittenBookContent;

import java.util.Optional;
import java.util.UUID;

/** Which books are soulbooks, and whose soul each one holds. */
public final class Soulbooks {
	private static final String NAME = "soulbook";
	private static final String OWNER = "sphinx-kit:soulbook_owner";

	private Soulbooks() {
	}

	/** A signed book whose title or anvil name is "soulbook" in any case. */
	public static boolean isBound(ItemStack stack) {
		return stack.is(Items.WRITTEN_BOOK) && stack.getHoverName().getString().strip().equalsIgnoreCase(NAME);
	}

	/** Records {@code signer} on a newly signed soulbook, so the binding outlives a name change. Other books stay as they are. */
	public static ItemStack bind(ItemStack signed, UUID signer) {
		if (isBound(signed)) {
			CustomData.update(DataComponents.CUSTOM_DATA, signed, root -> root.store(OWNER, UUIDUtil.CODEC, signer));
		}
		return signed;
	}

	static Optional<UUID> recordedOwner(ItemStack stack) {
		return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().read(OWNER, UUIDUtil.CODEC);
	}

	/**
	 * The player a soulbook acts on, or null while they are offline or dead. A book that became a soulbook in an
	 * anvil has no recorded owner, so its author's name decides.
	 */
	static ServerPlayer availableOwner(PlayerList players, ItemStack soulbook) {
		Optional<UUID> recorded = recordedOwner(soulbook);
		ServerPlayer owner = recorded.isPresent() ? players.getPlayer(recorded.get())
				: players.getPlayerByName(soulbook.getOrDefault(DataComponents.WRITTEN_BOOK_CONTENT, WrittenBookContent.EMPTY).author());
		return owner != null && owner.isAlive() ? owner : null;
	}
}
