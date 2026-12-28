package net.caramel.sk.modules.soulbook.mixin;

import net.caramel.sk.modules.soulbook.SoulbookClaims;
import net.caramel.sk.modules.soulbook.SoulbookDrop;
import net.caramel.sk.modules.soulbook.SoulbookModule;
import net.caramel.sk.modules.soulbook.Soulbooks;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.WrittenBookContent;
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
	/** Cached binding/claim verification for written books so active soulbooks do not re-parse components every tick. */
	@Unique
	private ItemStack sk$checkedStack;
	@Unique
	private Component sk$checkedName;
	@Unique
	private WrittenBookContent sk$checkedContent;
	@Unique
	private CustomData sk$checkedData;
	@Unique
	private int sk$checkedClaimsVersion;
	@Unique
	private boolean sk$checkedResult;

	@Inject(method = "tick", at = @At("HEAD"), cancellable = true)
	private void sk$tickSoulbook(CallbackInfo ci) {
		if (!SoulbookModule.isEnabled()) {
			sk$soulbook = null;
			return;
		}
		ItemEntity book = (ItemEntity) (Object) this;
		if (!(book.level() instanceof ServerLevel level)) return;
		ItemStack stack = book.getItem();
		if (!stack.is(Items.WRITTEN_BOOK)) {
			if (sk$soulbook != null) {
				sk$soulbook.stop(level);
				sk$soulbook = null;
			}
			return;
		}
		if (!sk$actsAsSoulbook(level, stack)) {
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
	private void sk$afterSoulbookTick(CallbackInfo ci) {
		// HEAD already validated this entity for the current tick and cleared sk$soulbook if it stopped working.
		if (sk$soulbook == null || !SoulbookModule.isEnabled()) return;
		ItemEntity book = (ItemEntity) (Object) this;
		if (book.isAlive() && book.level() instanceof ServerLevel level) sk$soulbook.afterTick(level);
	}

	@Override
	public boolean sk$isDrowningBook() {
		return SoulbookModule.isEnabled() && sk$soulbook != null && sk$soulbook.isDrowning();
	}

	/** Sits past vanilla's immunity checks, so it runs only when the item would take damage. */
	@Inject(method = "hurtServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/item/ItemEntity;markHurt()V"), cancellable = true)
	private void sk$damageSoulbook(ServerLevel level, DamageSource source, float damage, CallbackInfoReturnable<Boolean> cir) {
		if (sk$isDrowningBook()) cir.setReturnValue(false);
		else if (SoulbookModule.isEnabled() && source.is(DamageTypeTags.IS_FIRE)) {
			ItemStack stack = ((ItemEntity) (Object) this).getItem();
			if (stack.is(Items.WRITTEN_BOOK) && sk$actsAsSoulbook(level, stack)) cir.setReturnValue(sk$soulbook.burn(level));
		}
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
	private boolean sk$actsAsSoulbook(ServerLevel level, ItemStack stack) {
		SoulbookClaims claims = SoulbookClaims.get(level.getServer());
		Component name = stack.get(DataComponents.CUSTOM_NAME);
		WrittenBookContent content = stack.get(DataComponents.WRITTEN_BOOK_CONTENT);
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		int version = claims.version();
		boolean active;
		if (stack == sk$checkedStack && name == sk$checkedName && content == sk$checkedContent
				&& data == sk$checkedData && version == sk$checkedClaimsVersion) {
			active = sk$checkedResult;
		} else {
			ItemEntity entity = (ItemEntity) (Object) this;
			if (!Soulbooks.isBound(stack)) {
				active = false;
				sk$cacheCheck(stack, name, content, data, version, false);
			} else {
				active = Soulbooks.isWorking(level.getServer(), entity);
				// Re-read stack in case isWorking bound a legacy book in place; only cache once it has a claim id.
				ItemStack current = entity.getItem();
				if (Soulbooks.hasRecordedId(current)) {
					sk$cacheCheck(current, current.get(DataComponents.CUSTOM_NAME),
							current.get(DataComponents.WRITTEN_BOOK_CONTENT),
							current.get(DataComponents.CUSTOM_DATA), claims.version(), active);
				} else {
					sk$checkedStack = null;
				}
			}
		}
		if (!active) return false;
		if (sk$soulbook == null) sk$soulbook = new SoulbookDrop((ItemEntity) (Object) this, false, false);
		return true;
	}

	@Unique
	private void sk$cacheCheck(ItemStack stack, Component name, WrittenBookContent content, CustomData data, int version, boolean result) {
		sk$checkedStack = stack;
		sk$checkedName = name;
		sk$checkedContent = content;
		sk$checkedData = data;
		sk$checkedClaimsVersion = version;
		sk$checkedResult = result;
	}
}
