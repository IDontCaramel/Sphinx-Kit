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

public record RateScalePlacementModifier(double multiplier) implements PlacementModifier {
    public static final MapCodec<RateScalePlacementModifier> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.doubleRange(0.0, 10.0).fieldOf("multiplier").forGetter(RateScalePlacementModifier::multiplier)
    ).apply(instance, RateScalePlacementModifier::new));

    @Override
    public void modify(PlacementContext context, RandomSource random, BlockPos pos, Consumer<BlockPos> output) {
        int whole = (int) Math.floor(multiplier);
        double fraction = multiplier - whole;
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
