package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caramel.sk.modules.itemmanager.ClickGuard;
import net.caramel.sk.modules.itemmanager.ItemLimits;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Menu buttons, such as enchanting a book or taking a lectern's book, stay within the caps. Every menu
 * overrides the button handler, so the guard sits at the packet that calls it.
 */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerMixin {
	@WrapOperation(method = "handleContainerButtonClick", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;clickMenuButton(Lnet/minecraft/world/entity/player/Player;I)Z"))
	private boolean sk$guardButton(AbstractContainerMenu menu, Player player, int button, Operation<Boolean> original) {
		if (!ItemLimits.applies(player)) return original.call(menu, player, button);
		return ClickGuard.produced(player, () -> original.call(menu, player, button));
	}
}
