package net.caramel.sk.modules.soulbook.mixin;

import net.caramel.sk.modules.soulbook.SoulbookModule;
import net.caramel.sk.modules.soulbook.Soulbooks;
import net.minecraft.world.item.crafting.BookCloningRecipe;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Soulbooks cannot be copied, or one signer would have several. */
@Mixin(BookCloningRecipe.class)
abstract class BookCloningRecipeMixin {
	@Inject(method = "matches(Lnet/minecraft/world/item/crafting/CraftingInput;Lnet/minecraft/world/level/Level;)Z",
			at = @At("HEAD"), cancellable = true)
	private void sk$denySoulbookCopy(CraftingInput input, Level level, CallbackInfoReturnable<Boolean> cir) {
		if (!SoulbookModule.isEnabled()) return;
		// The id check catches a soulbook that was renamed to something else and could be renamed back.
		if (input.items().stream().anyMatch(stack -> Soulbooks.isBound(stack) || Soulbooks.recordedId(stack).isPresent())) {
			cir.setReturnValue(false);
		}
	}
}
