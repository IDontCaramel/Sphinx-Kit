package net.caramel.sphinx.modules.itemmanager.mixin;

import net.caramel.sphinx.modules.itemmanager.LootScaling;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.function.Consumer;

/** Mob death loot, after Looting. Equipment and inventories a mob carried drop elsewhere and are not scaled. */
@Mixin(LivingEntity.class)
abstract class LivingEntityLootMixin {
	@ModifyArg(method = "dropFromLootTable(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;ZLnet/minecraft/resources/ResourceKey;Ljava/util/function/Consumer;)V",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/storage/loot/LootTable;getRandomItems(Lnet/minecraft/world/level/storage/loot/LootParams;JLjava/util/function/Consumer;)V"),
			index = 2)
	private Consumer<ItemStack> sphinx$scaleDeathLoot(Consumer<ItemStack> output) {
		return LootScaling.scale(output, ((LivingEntity) (Object) this).getRandom());
	}
}
