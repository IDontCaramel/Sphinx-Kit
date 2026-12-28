package net.caramel.sk.modules.soulbook.mixin;

import net.caramel.sk.modules.soulbook.SoulCurses;
import net.caramel.sk.modules.soulbook.SoulbookModule;
import net.caramel.sk.modules.soulbook.Soulbooks;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
	/** A cursed player does not heal. Peaceful regeneration alone would cancel out the burning. */
	@Inject(method = {"heal", "healNaturally"}, at = @At("HEAD"), cancellable = true)
	private void sk$denyCursedHealing(float amount, CallbackInfo ci) {
		if (SoulCurses.hasActiveCurses() && SoulbookModule.isEnabled() && (Object) this instanceof ServerPlayer player
				&& SoulCurses.get(player.level().getServer()).isCursed(player.getUUID())) ci.cancel();
	}

	/**
	 * Dolphins and allays discard the item entity with the book still in it, which would look like the book was
	 * destroyed. Players always empty it themselves and may report more than they took.
	 */
	@Inject(method = "take", at = @At("TAIL"))
	private void sk$emptyTakenSoulbook(Entity entity, int count, CallbackInfo ci) {
		if (!SoulbookModule.isEnabled() || (Object) this instanceof Player || !(entity instanceof ItemEntity item)
				|| item.level().isClientSide()) return;
		ItemStack stack = item.getItem();
		if (stack.is(Items.WRITTEN_BOOK) && Soulbooks.hasRecordedId(stack) && count >= stack.getCount()) item.setItem(ItemStack.EMPTY);
	}
}
