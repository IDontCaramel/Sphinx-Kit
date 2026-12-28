package net.caramel.sk.modules.itemmanager.mixin;

import net.caramel.sk.modules.itemmanager.EnchantRules;
import net.caramel.sk.modules.itemmanager.ItemManagerModule;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.ItemCombinerMenu;
import net.minecraft.world.inventory.ItemCombinerMenuSlotDefinition;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * An anvil shows no result that adds or raises an enchantment past the target item's rule, and refuses to hand one
 * out if the rule changed after the preview, so no levels, materials or anvil durability are spent.
 */
@Mixin(AnvilMenu.class)
abstract class AnvilMenuMixin extends ItemCombinerMenu {
	@Shadow
	@Final
	private DataSlot cost;

	private AnvilMenuMixin(MenuType<?> type, int containerId, Inventory inventory, ContainerLevelAccess access,
			ItemCombinerMenuSlotDefinition slots) {
		super(type, containerId, inventory, access, slots);
	}

	@Inject(method = "createResult", at = @At("TAIL"))
	private void sk$hideBlockedResult(CallbackInfo ci) {
		if (ItemManagerModule.hasEnchantRules() && EnchantRules.blocksAnvil(inputSlots.getItem(0), resultSlots.getItem(0))) {
			resultSlots.setItem(0, ItemStack.EMPTY);
			cost.set(0);
		}
	}

	@Inject(method = "mayPickup", at = @At("HEAD"), cancellable = true)
	private void sk$recheck(Player player, boolean hasItem, CallbackInfoReturnable<Boolean> cir) {
		if (ItemManagerModule.hasEnchantRules() && EnchantRules.blocksAnvil(inputSlots.getItem(0), resultSlots.getItem(0))) cir.setReturnValue(false);
	}
}
