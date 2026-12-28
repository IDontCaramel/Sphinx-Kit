package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.caramel.sk.modules.itemmanager.ItemLimits;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import org.spongepowered.asm.mixin.Mixin;

/** Filled buckets, bottles and other item-use results: what exceeds a cap drops at the player's feet. */
@Mixin(ItemUtils.class)
abstract class ItemUtilsMixin {
	@WrapMethod(method = "createFilledResult(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/item/ItemStack;Z)Lnet/minecraft/world/item/ItemStack;")
	private static ItemStack sk$deliver(ItemStack used, Player player, ItemStack result, boolean limitCreativeStackSize, Operation<ItemStack> original) {
		if (!ItemLimits.applies(player)) return original.call(used, player, result, limitCreativeStackSize);
		return ItemLimits.filledResult(used, player, result, () -> original.call(used, player, result, limitCreativeStackSize));
	}
}
