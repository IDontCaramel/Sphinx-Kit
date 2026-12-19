package net.caramel.sk.modules.soulbook.mixin;

import net.caramel.sk.modules.soulbook.SoulCurses;
import net.caramel.sk.modules.soulbook.SoulbookModule;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A cursed player does not heal. Peaceful regeneration alone would cancel out the burning. */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
	@Inject(method = {"heal", "healNaturally"}, at = @At("HEAD"), cancellable = true)
	private void sk$denyCursedHealing(float amount, CallbackInfo ci) {
		if (SoulbookModule.isEnabled() && (Object) this instanceof ServerPlayer player
				&& SoulCurses.get(player.level().getServer()).isCursed(player.getUUID())) ci.cancel();
	}
}
