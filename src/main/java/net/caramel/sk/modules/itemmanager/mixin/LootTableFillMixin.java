package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.caramel.sk.modules.itemmanager.LootChances;
import net.caramel.sk.modules.itemmanager.LootScaling;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Loot that fills a chest, barrel, chest minecart or other container the first time it opens. Vanilla
 * places the ordinary amount; bonus items then fill only the capacity that is left.
 */
@Mixin(LootTable.class)
abstract class LootTableFillMixin {
	@WrapOperation(method = "fill", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/storage/loot/LootTable;getRandomItems(Lnet/minecraft/world/level/storage/loot/LootContext;)Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"))
	private ObjectArrayList<ItemStack> sk$scaleContainerLoot(LootTable table, LootContext context, Operation<ObjectArrayList<ItemStack>> original,
			@Local(argsOnly = true) LootParams params, @Share("bonus") LocalRef<List<ItemStack>> bonus) {
		List<ItemStack> rolled = LootChances.apply(table, params, original.call(table, context), context.getRandom());
		LootScaling.ContainerLoot split = LootScaling.splitForContainer(rolled, context.getRandom());
		bonus.set(split.bonus());
		return LootScaling.asArrayList(split.ordinary());
	}

	@Inject(method = "fill", at = @At("RETURN"))
	private void sk$placeBonus(Container container, LootParams params, long seed, CallbackInfo ci,
			@Share("bonus") LocalRef<List<ItemStack>> bonus) {
		List<ItemStack> extra = bonus.get();
		if (extra != null && !extra.isEmpty()) LootScaling.placeBonus(container, extra);
	}
}
