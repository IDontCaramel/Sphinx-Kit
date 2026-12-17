package net.caramel.sphinx.modules.itemmanager.mixin;

import net.caramel.sphinx.modules.itemmanager.ItemLimits;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.LecternMenu;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Taking a book the caps do not allow leaves it on the lectern. Vanilla removes the book before delivering it. */
@Mixin(LecternMenu.class)
abstract class LecternMenuMixin {
	@Shadow
	@Final
	private Container lectern;

	@Inject(method = "clickMenuButton", at = @At("HEAD"), cancellable = true)
	private void sphinx$keepBlockedBook(Player player, int button, CallbackInfoReturnable<Boolean> cir) {
		if (button == 3 && !ItemLimits.mayTake(player, lectern.getItem(0))) cir.setReturnValue(false);
	}
}
