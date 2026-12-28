package net.caramel.sk.modules.itemmanager.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.caramel.sk.modules.itemmanager.ClickGuard;
import net.caramel.sk.modules.itemmanager.ItemLimits;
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
	private InteractionResult sk$guardInteract(Entity entity, InteractionHand hand, Vec3 location, Operation<InteractionResult> original) {
		Player player = (Player) (Object) this;
		if (!ItemLimits.applies(player)) return original.call(entity, hand, location);
		return ClickGuard.produced(player, () -> original.call(entity, hand, location));
	}
}
