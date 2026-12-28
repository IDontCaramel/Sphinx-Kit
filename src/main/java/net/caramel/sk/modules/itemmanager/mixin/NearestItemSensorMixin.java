package net.caramel.sk.modules.itemmanager.mixin;

import net.caramel.sk.modules.itemmanager.DeathProtection;
import net.caramel.sk.modules.itemmanager.ItemManagerModule;
import net.minecraft.world.entity.ai.sensing.NearestItemSensor;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.function.Predicate;

/** Keeps allays, piglins and villagers from walking to reserved items, which they could never pick up. */
@Mixin(NearestItemSensor.class)
abstract class NearestItemSensorMixin {
	@Unique
	private static final Predicate<ItemEntity> SK_NOT_RESERVED = item -> !((DeathProtection.Reservable) item).sk$isReserved();

	@ModifyArg(method = "doTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Mob;)V", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/level/ServerLevel;getEntitiesOfClass(Ljava/lang/Class;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"))
	private Predicate<ItemEntity> sk$ignoreReserved(Predicate<ItemEntity> original) {
		return ItemManagerModule.settings() == null ? original : original.and(SK_NOT_RESERVED);
	}
}
