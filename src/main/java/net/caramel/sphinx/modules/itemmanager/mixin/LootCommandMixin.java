package net.caramel.sphinx.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caramel.sphinx.modules.itemmanager.LootScaling;
import net.minecraft.server.commands.LootCommand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** {@code /loot ... mine} is an administrative grant, so its block drops keep vanilla amounts. */
@Mixin(LootCommand.class)
abstract class LootCommandMixin {
	@WrapOperation(method = "dropBlockLoot", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/block/state/BlockState;getDrops(Lnet/minecraft/world/level/storage/loot/LootParams$Builder;)Ljava/util/List;"))
	private static List<ItemStack> sphinx$unscaled(BlockState state, LootParams.Builder params, Operation<List<ItemStack>> original) {
		return LootScaling.unscaled(() -> original.call(state, params));
	}
}
