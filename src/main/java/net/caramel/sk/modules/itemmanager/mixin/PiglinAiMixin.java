package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.caramel.sk.modules.itemmanager.LootScaling;
import net.minecraft.world.entity.monster.piglin.PiglinAi;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** What a piglin gives in return for gold. */
@Mixin(PiglinAi.class)
abstract class PiglinAiMixin {
	@WrapOperation(method = "getBarterResponseItems", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/storage/loot/LootTable;getRandomItems(Lnet/minecraft/world/level/storage/loot/LootParams;)Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"))
	private static ObjectArrayList<ItemStack> sk$scaleBarter(LootTable table, LootParams params, Operation<ObjectArrayList<ItemStack>> original) {
		return LootScaling.generate(table, params, original.call(table, params));
	}
}
