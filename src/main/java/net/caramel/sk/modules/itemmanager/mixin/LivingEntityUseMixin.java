package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.caramel.sk.modules.itemmanager.ClickGuard;
import net.caramel.sk.modules.itemmanager.ItemLimits;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;

/** A finished item use, such as the last milk bucket or bowl of stew, leaves its remainder within the caps. */
@Mixin(LivingEntity.class)
abstract class LivingEntityUseMixin {
	@WrapMethod(method = "completeUsingItem")
	private void sk$guardCompleteUse(Operation<Void> original) {
		if (!((Object) this instanceof Player player) || !ItemLimits.applies(player)) {
			original.call();
			return;
		}
		ClickGuard.produced(player, () -> original.call());
	}
}
