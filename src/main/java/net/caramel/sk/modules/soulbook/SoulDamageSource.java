package net.caramel.sk.modules.soulbook;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.LivingEntity;

import java.util.Set;

/**
 * Vanilla burning or drowning damage with the soulbook's death message. It reuses a vanilla damage type because
 * vanilla clients would not know a new one, so what sets it apart from that type is decided here.
 */
final class SoulDamageSource extends DamageSource {
	/** Left out so that fire resistance and the fire and drowning game rules do not stop a curse. */
	private static final Set<TagKey<DamageType>> REMOVED = Set.of(DamageTypeTags.IS_FIRE, DamageTypeTags.IS_DROWNING);
	private static final Set<TagKey<DamageType>> ADDED = Set.of(DamageTypeTags.BYPASSES_EFFECTS,
			DamageTypeTags.BYPASSES_ENCHANTMENTS, DamageTypeTags.BYPASSES_COOLDOWN);

	private final SoulCurse curse;

	private SoulDamageSource(Holder<DamageType> type, SoulCurse curse) {
		super(type);
		this.curse = curse;
	}

	static SoulDamageSource of(ServerLevel level, SoulCurse curse) {
		return new SoulDamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(curse.kind().damageType), curse);
	}

	@Override
	public boolean is(TagKey<DamageType> tag) {
		return ADDED.contains(tag) || !REMOVED.contains(tag) && super.is(tag);
	}

	@Override
	public Component getLocalizedDeathMessage(LivingEntity victim) {
		return deathMessage(victim.getDisplayName(), curse);
	}

	static Component deathMessage(Component victimName, SoulCurse curse) {
		String by = curse.thrower().map(name -> " by " + name).orElse("");
		Component message = Component.empty().append(victimName).append("'s soul was " + curse.kind().deathVerb + by);
		// Discord MC Chat reads the root translation key and arguments. Vanilla's "options.value" renders just "%s".
		return Component.translatable("options.value", message);
	}
}
