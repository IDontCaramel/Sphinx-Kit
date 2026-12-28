package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caramel.sk.modules.itemmanager.EnchantRules;
import net.caramel.sk.modules.itemmanager.ItemManagerModule;
import net.minecraft.core.Holder;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.stream.Stream;

/**
 * An enchanting table never rolls blocked enchantments and lowers limited ones. It offers nothing for a blocked
 * item and refuses stale offers, so nothing is spent.
 */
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
	public Container sk$enchantSlots() {
		return enchantSlots;
	}

	/** Previews and purchases both roll here from the same seed, so they stay in step. */
	@WrapOperation(method = "getEnchantmentList", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/item/enchantment/EnchantmentHelper;selectEnchantment(Lnet/minecraft/util/RandomSource;Lnet/minecraft/world/item/ItemStack;ILjava/util/stream/Stream;)Ljava/util/List;"))
	private List<EnchantmentInstance> sk$applyLimits(RandomSource random, ItemStack stack, int cost, Stream<Holder<Enchantment>> enchantments,
			Operation<List<EnchantmentInstance>> original) {
		if (!ItemManagerModule.hasEnchantRules()) return original.call(random, stack, cost, enchantments);
		return EnchantRules.capped(stack, original.call(random, stack, cost, EnchantRules.rollable(stack, enchantments)));
	}

	/** Hides offers the rule left without any enchantment. */
	@Inject(method = "slotsChanged", at = @At("TAIL"))
	private void sk$hideOffers(Container container, CallbackInfo ci) {
		if (!ItemManagerModule.hasEnchantRules() || container != enchantSlots || !EnchantRules.restricted(enchantSlots.getItem(0))) return;
		boolean blocked = EnchantRules.blocked(enchantSlots.getItem(0));
		for (int i = 0; i < costs.length; i++) {
			if (!blocked && enchantClue[i] >= 0) continue;
			costs[i] = 0;
			enchantClue[i] = -1;
			levelClue[i] = -1;
		}
		((EnchantmentMenu) (Object) this).broadcastChanges();
	}

	@Inject(method = "clickMenuButton", at = @At("HEAD"), cancellable = true)
	private void sk$refuseBlocked(Player player, int buttonId, CallbackInfoReturnable<Boolean> cir) {
		if (ItemManagerModule.hasEnchantRules() && EnchantRules.blocked(enchantSlots.getItem(0))) cir.setReturnValue(false);
	}
}
