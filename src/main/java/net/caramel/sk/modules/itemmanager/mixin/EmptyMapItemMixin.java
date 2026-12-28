package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caramel.sk.modules.itemmanager.ItemLimits;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.EmptyMapItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A new map that exceeds a cap drops at the player's feet. */
@Mixin(EmptyMapItem.class)
abstract class EmptyMapItemMixin {
	@WrapOperation(method = "use", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Inventory;add(Lnet/minecraft/world/item/ItemStack;)Z"))
	private boolean sk$deliver(Inventory inventory, ItemStack stack, Operation<Boolean> original) {
		if (!ItemLimits.applies(inventory.player)) return original.call(inventory, stack);
		return ItemLimits.deliver(inventory.player, stack, part -> original.call(inventory, part));
	}
}
