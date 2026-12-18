package net.caramel.sphinx.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.caramel.sphinx.modules.itemmanager.LootScaling;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Loot an entity interaction generates: shearing, brushing and villager gifts. */
@Mixin(LivingEntity.class)
abstract class EntityInteractLootMixin {
	@ModifyExpressionValue(method = "dropFromLootTable(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/resources/ResourceKey;Ljava/util/function/Function;Ljava/util/function/BiConsumer;)Z",
			at = @At(value = "INVOKE",
					target = "Lnet/minecraft/world/level/storage/loot/LootTable;getRandomItems(Lnet/minecraft/world/level/storage/loot/LootParams;)Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"))
	private ObjectArrayList<ItemStack> sphinx$scaleInteractLoot(ObjectArrayList<ItemStack> items, @Local(argsOnly = true) ServerLevel level) {
		List<ItemStack> scaled = LootScaling.scale(items, level.getRandom());
		return scaled == items ? items : new ObjectArrayList<>(scaled);
	}
}
