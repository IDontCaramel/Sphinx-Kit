package net.caramel.sk.modules.soulbook.mixin;

import net.caramel.sk.modules.soulbook.SoulbookDrop;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Hoppers ignore an item's pickup delay. */
@Mixin(HopperBlockEntity.class)
abstract class HopperBlockEntityMixin {
	@Inject(method = "addItem(Lnet/minecraft/world/Container;Lnet/minecraft/world/entity/item/ItemEntity;)Z",
			at = @At("HEAD"), cancellable = true)
	private static void sk$leaveDrowningBook(Container hopper, ItemEntity item, CallbackInfoReturnable<Boolean> cir) {
		if (((SoulbookDrop.Carrier) item).sk$isDrowningBook()) cir.setReturnValue(false);
	}
}
