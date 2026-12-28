package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caramel.sk.modules.itemmanager.ItemLimits;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Arrows and tridents on the ground stay there when the caps leave no room. */
@Mixin(AbstractArrow.class)
abstract class AbstractArrowMixin {
	@WrapOperation(method = "tryPickup", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Inventory;add(Lnet/minecraft/world/item/ItemStack;)Z"))
	private boolean sk$deliver(Inventory inventory, ItemStack stack, Operation<Boolean> original) {
		if (!ItemLimits.applies(inventory.player)) return original.call(inventory, stack);
		return ItemLimits.deliver(inventory.player, stack, part -> original.call(inventory, part));
	}
}
