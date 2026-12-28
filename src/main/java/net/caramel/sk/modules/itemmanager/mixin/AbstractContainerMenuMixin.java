package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caramel.sk.modules.itemmanager.ClickGuard;
import net.caramel.sk.modules.itemmanager.ItemLimits;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Every click in every menu runs under the caps; shift-click repeats stop after the first overflow. */
@Mixin(AbstractContainerMenu.class)
abstract class AbstractContainerMenuMixin {
	@WrapMethod(method = "clicked")
	private void sk$guardClick(int slotIndex, int buttonNum, ContainerInput input, Player player, Operation<Void> original) {
		if (!ItemLimits.applies(player)) {
			original.call(slotIndex, buttonNum, input, player);
			return;
		}
		ClickGuard.clicked((AbstractContainerMenu) (Object) this, slotIndex, buttonNum, input, player, () -> original.call(slotIndex, buttonNum, input, player));
	}

	@WrapOperation(method = "doClick", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;quickMoveStack(Lnet/minecraft/world/entity/player/Player;I)Lnet/minecraft/world/item/ItemStack;"))
	private ItemStack sk$stopAfterOverflow(AbstractContainerMenu menu, Player player, int slotIndex, Operation<ItemStack> original) {
		ItemStack moved = original.call(menu, player, slotIndex);
		return ClickGuard.overflowed() ? ItemStack.EMPTY : moved;
	}
}
