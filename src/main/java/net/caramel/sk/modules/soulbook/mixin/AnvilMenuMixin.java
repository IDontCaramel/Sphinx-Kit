package net.caramel.sk.modules.soulbook.mixin;

import net.caramel.sk.modules.soulbook.SoulbookClaims;
import net.caramel.sk.modules.soulbook.SoulbookModule;
import net.caramel.sk.modules.soulbook.Soulbooks;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.ItemCombinerMenu;
import net.minecraft.world.inventory.ItemCombinerMenuSlotDefinition;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;
import java.util.UUID;

/** Renaming a signed book makes it its author's soulbook, unless the author already has one. */
@Mixin(AnvilMenu.class)
abstract class AnvilMenuMixin extends ItemCombinerMenu {
	@Shadow
	@Final
	private DataSlot cost;

	/** Signer and id of the new soulbook in the result slot. Both are null when there is none. */
	@Unique
	private UUID sk$newSigner;
	@Unique
	private UUID sk$newBook;

	private AnvilMenuMixin(MenuType<?> type, int containerId, Inventory inventory, ContainerLevelAccess access,
			ItemCombinerMenuSlotDefinition slots) {
		super(type, containerId, inventory, access, slots);
	}

	@Inject(method = "createResult", at = @At("RETURN"))
	private void sk$prepareSoulbook(CallbackInfo ci) {
		sk$newSigner = null;
		sk$newBook = null;
		ItemStack result = resultSlots.getItem(0);
		if (!SoulbookModule.isEnabled() || !(player instanceof ServerPlayer serverPlayer) || !Soulbooks.isBound(result)) return;
		MinecraftServer server = serverPlayer.level().getServer();
		SoulbookClaims claims = SoulbookClaims.get(server);
		if (claims.isCurrent(result)) return;
		Optional<UUID> signer = Soulbooks.signer(server, result);
		// Nobody to count it against yet. The book claims its place when it is first dropped with its author online.
		if (signer.isEmpty()) return;
		if (result.getCount() > 1) {
			sk$refuse(serverPlayer, "Only one book at a time can become a soulbook.");
		} else if (claims.hasBook(signer.get())) {
			sk$refuse(serverPlayer, "The author of this book already has a soulbook.");
		} else {
			sk$newSigner = signer.get();
			sk$newBook = UUID.randomUUID();
			Soulbooks.bind(result, sk$newSigner, sk$newBook);
		}
	}

	/** The signer may have got another soulbook since the result was shown. */
	@Inject(method = "mayPickup", at = @At("HEAD"), cancellable = true)
	private void sk$recheckSoulbook(Player player, boolean hasItem, CallbackInfoReturnable<Boolean> cir) {
		if (sk$newSigner != null && SoulbookClaims.get(((ServerPlayer) player).level().getServer()).hasBook(sk$newSigner)) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "onTake", at = @At("HEAD"))
	private void sk$claimSoulbook(Player player, ItemStack carried, CallbackInfo ci) {
		if (sk$newSigner != null) SoulbookClaims.get(((ServerPlayer) player).level().getServer()).claim(sk$newSigner, sk$newBook);
	}

	@Unique
	private void sk$refuse(ServerPlayer player, String reason) {
		resultSlots.setItem(0, ItemStack.EMPTY);
		cost.set(0);
		player.sendSystemMessage(Component.literal(reason));
	}
}
