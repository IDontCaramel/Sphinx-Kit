package net.caramel.sk.modules.itemmanager.mixin;

import net.caramel.sk.modules.itemmanager.DeathProtection;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Protected categories drop reserved for their owner. Vanilla has already destroyed items with Curse of Vanishing here. */
@Mixin(Player.class)
abstract class PlayerDeathDropsMixin {
	@Inject(method = "dropEquipment", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Inventory;dropAll()V"))
	private void sk$dropProtected(ServerLevel level, CallbackInfo ci) {
		DeathProtection.dropProtected((Player) (Object) this);
	}
}
