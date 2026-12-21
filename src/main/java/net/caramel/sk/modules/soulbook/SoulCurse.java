package net.caramel.sk.modules.soulbook;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffects;

import java.util.Optional;

/**
 * What a soulbook is doing to its owner until they die.
 *
 * @param thrower who threw the book, empty when nobody did, such as a dispenser.
 * @param air the owner's remaining air in ticks. Only {@link Kind#DROWN} uses it.
 */
record SoulCurse(Kind kind, Optional<String> thrower, int air) {
	enum Kind implements StringRepresentable {
		BURN("burn", "burnt", DamageTypes.ON_FIRE, 1.0F, MobEffects.FIRE_RESISTANCE),
		DROWN("drown", "drowned", DamageTypes.DROWN, 2.0F, MobEffects.WATER_BREATHING);

		private static final Codec<Kind> CODEC = StringRepresentable.fromEnum(Kind::values);

		private final String id;
		final String deathVerb;
		final ResourceKey<DamageType> damageType;
		final float damagePerSecond;
		final Holder<MobEffect> protection;

		Kind(String id, String deathVerb, ResourceKey<DamageType> damageType, float damagePerSecond, Holder<MobEffect> protection) {
			this.id = id;
			this.deathVerb = deathVerb;
			this.damageType = damageType;
			this.damagePerSecond = damagePerSecond;
			this.protection = protection;
		}

		@Override
		public String getSerializedName() {
			return id;
		}
	}

	static final Codec<SoulCurse> CODEC = RecordCodecBuilder.create(fields -> fields.group(
			Kind.CODEC.fieldOf("kind").forGetter(SoulCurse::kind),
			Codec.STRING.optionalFieldOf("thrower").forGetter(SoulCurse::thrower),
			Codec.INT.optionalFieldOf("air", 0).forGetter(SoulCurse::air)).apply(fields, SoulCurse::new));

	SoulCurse withAir(int remaining) {
		return new SoulCurse(kind, thrower, remaining);
	}
}
