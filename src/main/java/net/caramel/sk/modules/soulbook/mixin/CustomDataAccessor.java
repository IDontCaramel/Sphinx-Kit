package net.caramel.sk.modules.soulbook.mixin;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Zero-copy read-only access to {@link CustomData}'s underlying tag. Callers must never mutate it. */
@Mixin(CustomData.class)
public interface CustomDataAccessor {
	@Accessor("tag")
	CompoundTag sk$tag();
}
