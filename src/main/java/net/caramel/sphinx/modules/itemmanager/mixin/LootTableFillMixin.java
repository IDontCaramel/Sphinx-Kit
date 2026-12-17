package net.caramel.sphinx.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.caramel.sphinx.modules.itemmanager.LootScaling;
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
	private ObjectArrayList<ItemStack> sphinx$scaleContainerLoot(LootTable table, LootContext context, Operation<ObjectArrayList<ItemStack>> original,
			@Share("bonus") LocalRef<List<ItemStack>> bonus) {
		ObjectArrayList<ItemStack> rolled = original.call(table, context);
		LootScaling.ContainerLoot split = LootScaling.splitForContainer(rolled, context.getRandom());
		bonus.set(split.bonus());
		return split.ordinary() == rolled ? rolled : new ObjectArrayList<>(split.ordinary());
	}

	@Inject(method = "fill", at = @At("RETURN"))
	private void sphinx$placeBonus(Container container, LootParams params, long seed, CallbackInfo ci,
			@Share("bonus") LocalRef<List<ItemStack>> bonus) {
		List<ItemStack> extra = bonus.get();
		if (extra != null && !extra.isEmpty()) LootScaling.placeBonus(container, extra);
	}
}
