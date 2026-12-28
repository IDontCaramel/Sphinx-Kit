package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.caramel.sk.modules.itemmanager.ItemManagerModule;
import net.caramel.sk.modules.itemmanager.LootChances;
import net.caramel.sk.modules.itemmanager.LootScaling;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Suspicious sand and gravel. The block holds a single stack, so the rate applies when that stack drops. */
@Mixin(BrushableBlockEntity.class)
abstract class BrushableBlockEntityMixin {
	@WrapOperation(method = "unpackLootTable", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/storage/loot/LootTable;getRandomItems(Lnet/minecraft/world/level/storage/loot/LootParams;J)Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"))
	private ObjectArrayList<ItemStack> sk$applyChances(LootTable table, LootParams params, long seed, Operation<ObjectArrayList<ItemStack>> original) {
		ObjectArrayList<ItemStack> rolled = original.call(table, params, seed);
		if (!ItemManagerModule.hasLootChances()) return rolled;
		RandomSource random = params.getLevel().getRandom();
		List<ItemStack> result = LootChances.apply(table, params, rolled, random);
		// Several boosted items can each find a place in the loot, but only one fits in the block.
		if (result != rolled && result.size() > 1) return ObjectArrayList.of(result.get(random.nextInt(result.size())));
		return LootScaling.asArrayList(result);
	}

	@WrapOperation(method = "dropContent", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/level/ServerLevel;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"))
	private boolean sk$scaleDrop(ServerLevel level, Entity entity, Operation<Boolean> original) {
		if (!LootScaling.hasRateRules() || !(entity instanceof ItemEntity drop)) return original.call(level, entity);
		List<ItemStack> found = List.of(drop.getItem());
		List<ItemStack> scaled = LootScaling.scale(found, level.getRandom());
		if (scaled == found) return original.call(level, entity);
		boolean added = false;
		for (ItemStack stack : scaled) {
			added |= original.call(level, new ItemEntity(level, drop.getX(), drop.getY(), drop.getZ(), stack, 0, 0, 0));
		}
		return added;
	}
}
