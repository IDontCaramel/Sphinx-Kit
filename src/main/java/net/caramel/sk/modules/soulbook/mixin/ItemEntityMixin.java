package net.caramel.sk.modules.soulbook.mixin;

import net.caramel.sk.modules.soulbook.SoulbookDrop;
import net.caramel.sk.modules.soulbook.SoulbookModule;
import net.caramel.sk.modules.soulbook.Soulbooks;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Hands a soulbook lying in the world to {@link SoulbookDrop}. */
@Mixin(ItemEntity.class)
abstract class ItemEntityMixin implements SoulbookDrop.Carrier {
	@Unique
	private static final String SK_DROWNING = "sphinx-kit:soulbook_drowning";
	@Unique
	private static final String SK_SETTLED = "sphinx-kit:soulbook_settled";

	/** Null until the item first acts as a soulbook. */
	@Unique
	private SoulbookDrop sk$soulbook;

	@Inject(method = "tick", at = @At("HEAD"), cancellable = true)
	private void sk$tickSoulbook(CallbackInfo ci) {
		ItemEntity book = (ItemEntity) (Object) this;
		if (!(book.level() instanceof ServerLevel level)) return;
		if (!sk$actsAsSoulbook(level)) {
			if (sk$soulbook != null) {
				sk$soulbook.stop(level);
				sk$soulbook = null;
			}
			return;
		}
		sk$soulbook.tick(level);
		if (book.isRemoved()) ci.cancel();
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void sk$holdSoulbookChunk(CallbackInfo ci) {
		ItemEntity book = (ItemEntity) (Object) this;
		if (book.isAlive() && book.level() instanceof ServerLevel level && sk$actsAsSoulbook(level)) sk$soulbook.holdChunk(level);
	}

	@Override
	public boolean sk$isDrowningBook() {
		return SoulbookModule.isEnabled() && sk$soulbook != null && sk$soulbook.isDrowning();
	}

	/** Sits past vanilla's immunity checks, so it runs only when the item would take damage. */
	@Inject(method = "hurtServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/item/ItemEntity;markHurt()V"), cancellable = true)
	private void sk$damageSoulbook(ServerLevel level, DamageSource source, float damage, CallbackInfoReturnable<Boolean> cir) {
		if (sk$isDrowningBook()) cir.setReturnValue(false);
		else if (source.is(DamageTypeTags.IS_FIRE) && sk$actsAsSoulbook(level)) cir.setReturnValue(sk$soulbook.burn(level));
	}

	@Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
	private void sk$saveSoulbook(ValueOutput output, CallbackInfo ci) {
		if (sk$soulbook == null) return;
		if (sk$soulbook.isDrowning()) output.putBoolean(SK_DROWNING, true);
		if (sk$soulbook.isSettled()) output.putBoolean(SK_SETTLED, true);
	}

	@Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
	private void sk$loadSoulbook(ValueInput input, CallbackInfo ci) {
		boolean settled = input.getBooleanOr(SK_SETTLED, false);
		boolean drowning = input.getBooleanOr(SK_DROWNING, false);
		if (settled || drowning) sk$soulbook = new SoulbookDrop((ItemEntity) (Object) this, settled, drowning);
	}

	@Unique
	private boolean sk$actsAsSoulbook(ServerLevel level) {
		ItemEntity entity = (ItemEntity) (Object) this;
		if (!SoulbookModule.isEnabled() || !Soulbooks.isBound(entity.getItem())
				|| !Soulbooks.isWorking(level.getServer(), entity)) return false;
		if (sk$soulbook == null) sk$soulbook = new SoulbookDrop(entity, false, false);
		return true;
	}
}
