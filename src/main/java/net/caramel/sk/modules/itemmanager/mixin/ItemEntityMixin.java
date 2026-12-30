package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.caramel.sk.modules.itemmanager.DeathProtection;
import net.caramel.sk.modules.itemmanager.ItemLimits;
import net.caramel.sk.modules.itemmanager.ItemManagerModule;
import net.caramel.sk.modules.itemmanager.PickupGrants;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Objects;
import java.util.UUID;

/** Ground pickup takes only what fits within the caps and leaves the rest in the item entity. Mobs leave items reserved for a player, and death drops stop being reserved after a while. */
@Mixin(ItemEntity.class)
abstract class ItemEntityMixin implements DeathProtection.Reservable {
	@Shadow
	private int age;
	@Shadow
	private int pickupDelay;
	@Shadow
	private UUID target;

	@Inject(method = "tick", at = @At("HEAD"))
	private void sk$releaseDeathDrop(CallbackInfo ci) {
		if (target == null || age < DeathProtection.RESERVED_TICKS || ItemManagerModule.settings() == null) return;
		if (((ItemEntity) (Object) this).removeAttached(DeathProtection.DEATH) != null) target = null;
	}

	/** Keeps drops from different deaths apart, as each has its own timer and permissions. */
	@Inject(method = "tryToMerge", at = @At("HEAD"), cancellable = true)
	private void sk$keepDeathsApart(ItemEntity other, CallbackInfo ci) {
		if (target == null || ItemManagerModule.settings() == null) return;
		if (!Objects.equals(((ItemEntity) (Object) this).getAttached(DeathProtection.DEATH), other.getAttached(DeathProtection.DEATH))) ci.cancel();
	}

	/** Treats a player with the owner's permission as the owner for this pickup. */
	@WrapMethod(method = "playerTouch")
	private void sk$allowFriend(Player player, Operation<Void> original) {
		ItemEntity item = (ItemEntity) (Object) this;
		UUID owner = target;
		UUID friend = player.getUUID();
		UUID death = owner == null || owner.equals(friend) || ItemManagerModule.settings() == null ? null : item.getAttached(DeathProtection.DEATH);
		if (death == null || !PickupGrants.allows(owner, friend, death)) {
			original.call(player);
			return;
		}
		int count = item.getItem().getCount();
		target = friend;
		try {
			original.call(player);
		} finally {
			target = owner;
		}
		if (item.isRemoved() || item.getItem().getCount() < count) {
			PickupGrants.use(owner, friend, death, player.level().getServer().getTickCount());
		}
	}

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
