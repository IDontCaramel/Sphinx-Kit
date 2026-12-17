package net.caramel.sphinx.modules.itemmanager.mixin;

import net.caramel.sphinx.modules.itemmanager.ItemLimits;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Taking a book the caps do not allow leaves it on the shelf. Vanilla removes the book before delivering it. */
@Mixin(ChiseledBookShelfBlock.class)
abstract class ChiseledBookShelfBlockMixin {
	@Inject(method = "removeBook", at = @At("HEAD"), cancellable = true)
	private static void sphinx$keepBlockedBook(Level level, BlockPos pos, Player player, ChiseledBookShelfBlockEntity shelf, int slot,
			CallbackInfo ci) {
		if (!level.isClientSide() && !ItemLimits.mayTake(player, shelf.getItem(slot))) ci.cancel();
	}
}
