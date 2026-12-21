package net.caramel.sk.modules.soulbook.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caramel.sk.modules.soulbook.SoulbookClaims;
import net.caramel.sk.modules.soulbook.SoulbookModule;
import net.caramel.sk.modules.soulbook.Soulbooks;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.FilteredText;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;
import java.util.UUID;

/** Binds a soulbook to the player who signs it, unless they already have one. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerMixin {
	@Shadow
	public ServerPlayer player;

	@Shadow
	private void updateBookContents(List<FilteredText> contents, int slot) {
	}

	@WrapOperation(method = "signBook", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/player/Inventory;setItem(ILnet/minecraft/world/item/ItemStack;)V"))
	private void sk$bindSoulbook(Inventory inventory, int slot, ItemStack signed, Operation<Void> original,
			FilteredText title, List<FilteredText> contents, int bookSlot) {
		if (SoulbookModule.isEnabled() && Soulbooks.isBound(signed)) {
			UUID id = UUID.randomUUID();
			if (!SoulbookClaims.get(player.level().getServer()).claim(player.getUUID(), id)) {
				// Keeps what they wrote in the unsigned book.
				updateBookContents(contents, slot);
				player.sendSystemMessage(Component.literal("You already have a soulbook. It must be used up or destroyed before you can sign another."));
				return;
			}
			Soulbooks.bind(signed, player.getUUID(), id);
		}
		original.call(inventory, slot, signed);
	}
}
