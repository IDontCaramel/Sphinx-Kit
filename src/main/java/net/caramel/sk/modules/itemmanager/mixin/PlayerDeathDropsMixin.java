package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caramel.sk.modules.itemmanager.DeathProtection;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Death drops skip protected categories. Vanilla has already destroyed items with Curse of Vanishing here. */
@Mixin(Player.class)
abstract class PlayerDeathDropsMixin {
	@WrapOperation(method = "dropEquipment", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Inventory;dropAll()V"))
	private void sk$keepProtected(Inventory inventory, Operation<Void> original) {
		DeathProtection.dropUnprotected(inventory, () -> original.call(inventory));
	}
}
