package net.caramel.sk.modules.itemmanager.mixin;

import net.caramel.sk.modules.itemmanager.ItemLimits;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/** Ground pickup takes only what fits within the caps. The rest stays in the item entity. */
@Mixin(ItemEntity.class)
abstract class ItemEntityMixin {
	@Shadow
	private int pickupDelay;
	@Shadow
	private UUID target;

	@Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
	private void sk$limitPickup(Player player, CallbackInfo ci) {
		if (pickupDelay != 0 || target != null && !target.equals(player.getUUID()) || player.level().isClientSide()) return;
		if (ItemLimits.limitPickup((ItemEntity) (Object) this, player)) ci.cancel();
	}
}
