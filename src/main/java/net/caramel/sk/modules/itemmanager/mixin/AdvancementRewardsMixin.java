package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caramel.sk.modules.itemmanager.ItemLimits;
import net.minecraft.advancements.AdvancementRewards;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Advancement reward items past a cap drop at the player's feet. */
@Mixin(AdvancementRewards.class)
abstract class AdvancementRewardsMixin {
	@WrapOperation(method = "grant", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;addItem(Lnet/minecraft/world/item/ItemStack;)Z"))
	private boolean sk$deliver(ServerPlayer player, ItemStack stack, Operation<Boolean> original) {
		if (!ItemLimits.applies(player)) return original.call(player, stack);
		boolean delivered = ItemLimits.deliver(player, stack, part -> original.call(player, part));
		// Vanilla reserves an undelivered reward for its recipient, who cannot take it while capped.
		// Over-cap rewards drop as ordinary items instead.
		if (!delivered) {
			ItemLimits.dropAtFeet(player, stack.copy());
			stack.setCount(0);
			return true;
		}
		return delivered;
	}
}
