package net.caramel.sk.modules.totem.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.caramel.sk.modules.totem.TotemModule;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;

/** A player's totem does nothing while they wait out the cooldown. Mobs are not affected. */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
	@WrapMethod(method = "checkTotemDeathProtection")
	private boolean sk$limitTotems(DamageSource source, Operation<Boolean> original) {
		if (!((Object) this instanceof ServerPlayer player)) return original.call(source);
		if (TotemModule.onCooldown(player)) return false;
		boolean saved = original.call(source);
		if (saved) TotemModule.used(player);
		return saved;
	}
}
