package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.caramel.sk.modules.itemmanager.LootScaling;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.storage.loot.LootParams;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Block drops, from mining, explosions and other block breaking, after Fortune and Silk Touch. */
@Mixin(BlockBehaviour.BlockStateBase.class)
abstract class BlockStateDropsMixin {
	@ModifyReturnValue(method = "getDrops", at = @At("RETURN"))
	private List<ItemStack> sk$scaleDrops(List<ItemStack> drops, LootParams.Builder params) {
		// A moving piston block returns its moved state's drops, which were already scaled.
		if (!LootScaling.hasRateRules() || drops.isEmpty() || LootScaling.inLootCommand()
				|| ((BlockBehaviour.BlockStateBase) (Object) this).getBlock() instanceof MovingPistonBlock) return drops;
		return LootScaling.scale(drops, params.getLevel().getRandom());
	}
}
