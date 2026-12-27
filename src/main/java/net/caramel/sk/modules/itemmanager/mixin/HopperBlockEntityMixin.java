package net.caramel.sk.modules.itemmanager.mixin;

import net.caramel.sk.modules.itemmanager.DeathProtection;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Hoppers and hopper minecarts leave items reserved for a player. */
@Mixin(HopperBlockEntity.class)
abstract class HopperBlockEntityMixin {
	@Inject(method = "addItem(Lnet/minecraft/world/Container;Lnet/minecraft/world/entity/item/ItemEntity;)Z",
			at = @At("HEAD"), cancellable = true)
	private static void sk$leaveReservedItem(Container hopper, ItemEntity item, CallbackInfoReturnable<Boolean> cir) {
		if (((DeathProtection.Reservable) item).sk$isReserved()) cir.setReturnValue(false);
	}
}
