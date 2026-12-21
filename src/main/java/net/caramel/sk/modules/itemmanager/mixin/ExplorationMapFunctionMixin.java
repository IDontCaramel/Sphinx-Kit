package net.caramel.sk.modules.itemmanager.mixin;

import net.caramel.sk.modules.itemmanager.LootChances;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.functions.ExplorationMapFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Searching for a structure on each of up to 99 extra tries could stall the server, so those tries yield no map. */
@Mixin(ExplorationMapFunction.class)
abstract class ExplorationMapFunctionMixin {
	@Inject(method = "run", at = @At("HEAD"), cancellable = true)
	private void sk$skipSearch(ItemStack stack, LootContext context, CallbackInfoReturnable<ItemStack> result) {
		if (LootChances.retrying()) result.setReturnValue(ItemStack.EMPTY);
	}
}
