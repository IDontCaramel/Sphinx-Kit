package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caramel.sk.modules.itemmanager.ItemLimits;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Extra items created by using an item, such as a returned bowl, drop at the player's feet past a cap. */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
	@WrapOperation(method = "handleExtraItemsCreatedOnUse", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Inventory;add(Lnet/minecraft/world/item/ItemStack;)Z"))
	private boolean sk$deliver(Inventory inventory, ItemStack stack, Operation<Boolean> original) {
		if (!ItemLimits.applies(inventory.player)) return original.call(inventory, stack);
		return ItemLimits.deliver(inventory.player, stack, part -> original.call(inventory, part));
	}
}
