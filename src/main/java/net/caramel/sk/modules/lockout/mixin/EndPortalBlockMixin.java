package net.caramel.sk.modules.lockout.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.caramel.sk.modules.lockout.LockoutModule;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EndPortalBlock.class)
abstract class EndPortalBlockMixin {
	@WrapWithCondition(method = "entityInside", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;showEndCredits()V"))
	private boolean lockout$beforeCredits(ServerPlayer player) {
		return LockoutModule.allowCredits(player);
	}

	@WrapMethod(method = "getPortalDestination")
	private TeleportTransition lockout$checkDestination(ServerLevel level, Entity entity, BlockPos pos, Operation<TeleportTransition> original) {
		// Check entry before the End platform is rebuilt. On exit, vanilla resolves the player's actual respawn dimension.
		boolean exiting = level.dimension() == Level.END;
		if (!exiting && LockoutModule.blocks(entity, Level.END)) return null;
		TeleportTransition result = original.call(level, entity, pos);
		if (exiting && result != null && LockoutModule.blocks(entity, result.newLevel().dimension())) return null;
		return result;
	}
}
