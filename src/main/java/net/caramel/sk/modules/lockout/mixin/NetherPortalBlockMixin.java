package net.caramel.sk.modules.lockout.mixin;

import net.caramel.sk.modules.lockout.LockoutModule;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NetherPortalBlock.class)
abstract class NetherPortalBlockMixin {
	/** Vanilla has applied the portal cooldown, but has yet to find or generate an exit portal. */
	@Inject(method = "getPortalDestination", at = @At("HEAD"), cancellable = true)
	private void lockout$checkDestination(ServerLevel level, Entity entity, BlockPos pos, CallbackInfoReturnable<TeleportTransition> cir) {
		if (LockoutModule.blocks(entity, level.dimension() == Level.NETHER ? Level.OVERWORLD : Level.NETHER)) {
			cir.setReturnValue(null);
		}
	}
}
