package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caramel.sk.modules.itemmanager.ItemLimits;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.FlowerPotBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A plant taken from a pot that exceeds a cap drops at the player's feet. */
@Mixin(FlowerPotBlock.class)
abstract class FlowerPotBlockMixin {
	@WrapOperation(method = "useWithoutItem", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;addItem(Lnet/minecraft/world/item/ItemStack;)Z"))
	private boolean sk$deliver(Player player, ItemStack stack, Operation<Boolean> original) {
		if (!ItemLimits.applies(player)) return original.call(player, stack);
		return ItemLimits.deliver(player, stack, part -> original.call(player, part));
	}
}
