package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.caramel.sk.modules.itemmanager.ClickGuard;
import net.caramel.sk.modules.itemmanager.ItemLimits;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;

/** Using an item or a block, such as a shelf, a bucket or a flower pot, stays within the caps. */
@Mixin(ServerPlayerGameMode.class)
abstract class ServerPlayerGameModeMixin {
	@WrapMethod(method = "useItem")
	private InteractionResult sk$guardUseItem(ServerPlayer player, Level level, ItemStack stack, InteractionHand hand,
			Operation<InteractionResult> original) {
		if (!ItemLimits.applies(player)) return original.call(player, level, stack, hand);
		return ClickGuard.produced(player, () -> original.call(player, level, stack, hand));
	}

	@WrapMethod(method = "useItemOn")
	private InteractionResult sk$guardUseItemOn(ServerPlayer player, Level level, ItemStack stack, InteractionHand hand,
			BlockHitResult hit, Operation<InteractionResult> original) {
		if (!ItemLimits.applies(player)) return original.call(player, level, stack, hand, hit);
		return ClickGuard.produced(player, () -> original.call(player, level, stack, hand, hit));
	}
}
