package net.caramel.sphinx.modules.itemmanager.mixin;

import net.caramel.sphinx.modules.itemmanager.EnchantRules;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.EnchantmentMenu;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Arrays;

/** An enchanting table offers nothing for a blocked item and refuses stale offers, so nothing is spent. */
@Mixin(EnchantmentMenu.class)
abstract class EnchantmentMenuMixin implements EnchantRules.EnchantingSlots {
	@Shadow
	@Final
	private Container enchantSlots;
	@Shadow
	@Final
	public int[] costs;
	@Shadow
	@Final
	public int[] enchantClue;
	@Shadow
	@Final
	public int[] levelClue;

	@Override
	public Container sphinx$enchantSlots() {
		return enchantSlots;
	}

	@Inject(method = "slotsChanged", at = @At("TAIL"))
	private void sphinx$hideOffers(Container container, CallbackInfo ci) {
		if (container != enchantSlots || !EnchantRules.blocked(enchantSlots.getItem(0))) return;
		Arrays.fill(costs, 0);
		Arrays.fill(enchantClue, -1);
		Arrays.fill(levelClue, -1);
		((EnchantmentMenu) (Object) this).broadcastChanges();
	}

	@Inject(method = "clickMenuButton", at = @At("HEAD"), cancellable = true)
	private void sphinx$refuseBlocked(Player player, int buttonId, CallbackInfoReturnable<Boolean> cir) {
		if (EnchantRules.blocked(enchantSlots.getItem(0))) cir.setReturnValue(false);
	}
}
