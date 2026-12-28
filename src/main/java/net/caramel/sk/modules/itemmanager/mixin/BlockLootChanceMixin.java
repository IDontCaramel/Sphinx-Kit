package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.caramel.sk.modules.itemmanager.ItemManagerModule;
import net.caramel.sk.modules.itemmanager.LootChances;
import net.caramel.sk.modules.itemmanager.LootScaling;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Chances for block drops. {@link BlockStateDropsMixin} applies the rates afterwards. */
@Mixin(BlockBehaviour.class)
abstract class BlockLootChanceMixin {
	@WrapOperation(method = "getDrops", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/storage/loot/LootTable;getRandomItems(Lnet/minecraft/world/level/storage/loot/LootParams;)Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"))
	private ObjectArrayList<ItemStack> sk$applyChances(LootTable table, LootParams params, Operation<ObjectArrayList<ItemStack>> original) {
		ObjectArrayList<ItemStack> rolled = original.call(table, params);
		if (!ItemManagerModule.hasLootChances() || LootScaling.inLootCommand()) return rolled;
		return LootScaling.asArrayList(LootChances.apply(table, params, rolled, params.getLevel().getRandom()));
	}
}
