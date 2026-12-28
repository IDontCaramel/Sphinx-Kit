package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.caramel.sk.modules.itemmanager.LootScaling;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.function.Consumer;

/** Mob death loot, after Looting. Equipment and inventories a mob carried drop elsewhere and are not scaled. */
@Mixin(LivingEntity.class)
abstract class LivingEntityLootMixin {
	@WrapOperation(method = "dropFromLootTable(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;ZLnet/minecraft/resources/ResourceKey;Ljava/util/function/Consumer;)V",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/storage/loot/LootTable;getRandomItems(Lnet/minecraft/world/level/storage/loot/LootParams;JLjava/util/function/Consumer;)V"))
	private void sk$scaleDeathLoot(LootTable table, LootParams params, long seed, Consumer<ItemStack> output, Operation<Void> original) {
		if (!LootScaling.hasLootRules()) {
			original.call(table, params, seed, output);
			return;
		}
		ObjectArrayList<ItemStack> rolled = new ObjectArrayList<>();
		original.call(table, params, seed, (Consumer<ItemStack>) rolled::add);
		LootScaling.generate(table, params, rolled).forEach(output);
	}
}
