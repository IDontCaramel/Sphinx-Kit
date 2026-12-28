package net.caramel.sk.modules.itemmanager.mixin;

import net.caramel.sk.modules.itemmanager.DeathProtection;
import net.caramel.sk.modules.itemmanager.ItemLimits;
import net.caramel.sk.modules.itemmanager.ItemManagerModule;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.UUID;

/** Ground pickup takes only what fits within the caps and leaves the rest in the item entity. Mobs leave items reserved for a player. */
@Mixin(ItemEntity.class)
abstract class ItemEntityMixin implements DeathProtection.Reservable {
	@Shadow
	private int pickupDelay;
	@Shadow
	private UUID target;

	@Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
	private void sk$limitPickup(Player player, CallbackInfo ci) {
		if (!ItemManagerModule.limitsApply() || pickupDelay != 0
				|| target != null && !target.equals(player.getUUID()) || player.level().isClientSide()) return;
		if (ItemLimits.limitPickup((ItemEntity) (Object) this, player)) ci.cancel();
	}

	@Override
	public boolean sk$isReserved() {
		return target != null && ItemManagerModule.settings() != null;
	}

	/** Mobs check this before picking an item up. Player pickup reads the delay field directly, so the owner is unaffected. */
	@Inject(method = "hasPickUpDelay", at = @At("HEAD"), cancellable = true)
	private void sk$hideReservedFromMobs(CallbackInfoReturnable<Boolean> cir) {
		if (sk$isReserved()) cir.setReturnValue(true);
	}
}
