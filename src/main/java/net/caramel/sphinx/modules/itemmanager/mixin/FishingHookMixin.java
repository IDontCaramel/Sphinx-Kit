package net.caramel.sphinx.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.caramel.sphinx.modules.itemmanager.LootScaling;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Fishing rewards, before they fly to the angler. */
@Mixin(FishingHook.class)
abstract class FishingHookMixin {
	@ModifyExpressionValue(method = "retrieve", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/storage/loot/LootTable;getRandomItems(Lnet/minecraft/world/level/storage/loot/LootParams;)Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"))
	private ObjectArrayList<ItemStack> sphinx$scaleCatch(ObjectArrayList<ItemStack> items) {
		List<ItemStack> scaled = LootScaling.scale(items, ((FishingHook) (Object) this).getRandom());
		return scaled == items ? items : new ObjectArrayList<>(scaled);
	}
}
