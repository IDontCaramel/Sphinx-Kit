package net.caramel.sk.modules.soulbook.mixin;

import net.caramel.sk.modules.soulbook.SoulbookModule;
import net.caramel.sk.modules.soulbook.Soulbooks;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.BookCloningRecipe;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** Soulbooks cannot be copied, or one signer would have several. */
@Mixin(BookCloningRecipe.class)
abstract class BookCloningRecipeMixin {
	@Inject(method = "matches(Lnet/minecraft/world/item/crafting/CraftingInput;Lnet/minecraft/world/level/Level;)Z",
			at = @At("HEAD"), cancellable = true)
	private void sk$denySoulbookCopy(CraftingInput input, Level level, CallbackInfoReturnable<Boolean> cir) {
		if (!SoulbookModule.isEnabled()) return;
		// The id check catches a soulbook that was renamed to something else and could be renamed back.
		List<ItemStack> items = input.items();
		for (int i = 0, size = items.size(); i < size; i++) {
			ItemStack stack = items.get(i);
			if (stack.is(Items.WRITTEN_BOOK) && (Soulbooks.isBound(stack) || Soulbooks.hasRecordedId(stack))) {
				cir.setReturnValue(false);
				return;
			}
		}
	}
}
