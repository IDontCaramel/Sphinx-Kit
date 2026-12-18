package net.caramel.sphinx.modules.density.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.util.InclusiveRange;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;

import java.util.function.Consumer;

public final class RateScalePlacementModifier implements PlacementModifier {
    public static final MapCodec<RateScalePlacementModifier> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.doubleRange(0.0, 10.0).fieldOf("multiplier").forGetter(RateScalePlacementModifier::multiplier)
    ).apply(instance, RateScalePlacementModifier::new));

    private final double multiplier;
    private final int whole;
    private final double fraction;

    public RateScalePlacementModifier(double multiplier) {
        this.multiplier = multiplier;
        this.whole = (int) Math.floor(multiplier);
        this.fraction = multiplier - whole;
    }

    public double multiplier() {
        return multiplier;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof RateScalePlacementModifier that && Double.compare(multiplier, that.multiplier) == 0;
    }

    @Override
    public int hashCode() {
        return Double.hashCode(multiplier);
    }

    @Override
    public String toString() {
        return "RateScalePlacementModifier[multiplier=" + multiplier + "]";
    }

    @Override
    public void modify(PlacementContext context, RandomSource random, BlockPos pos, Consumer<BlockPos> output) {
        // Downstream placement consumes randomness. Draw for the fractional attempt last.
        for (int i = 0; i < whole; i++) output.accept(pos);
        if (fraction > 0.0 && random.nextFloat() < fraction) output.accept(pos);
    }

    /** Only repeats or drops the incoming position, so the horizontal range stays the same. */
    @Override
    public InclusiveRange<Integer> modifyXzDomain(InclusiveRange<Integer> domain) {
        return domain;
    }

    @Override
    public MapCodec<? extends PlacementModifier> codec() {
        return CODEC;
    }
}
