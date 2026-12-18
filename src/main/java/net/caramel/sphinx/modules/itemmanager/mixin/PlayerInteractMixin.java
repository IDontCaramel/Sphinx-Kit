package net.caramel.sphinx.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.caramel.sphinx.modules.itemmanager.ClickGuard;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

/** Entity interactions, such as taking armor from a stand or an allay's item, stay within the caps. */
@Mixin(Player.class)
abstract class PlayerInteractMixin {
	@WrapMethod(method = "interactOn")
	private InteractionResult sphinx$guardInteract(Entity entity, InteractionHand hand, Vec3 location, Operation<InteractionResult> original) {
		return ClickGuard.produced((Player) (Object) this, () -> original.call(entity, hand, location));
	}
}
