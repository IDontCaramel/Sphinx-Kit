package net.caramel.sk.modules.soulbook.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ItemEntity.class)
public interface ItemEntityAccessor {
	@Accessor("DATA_ITEM")
	static EntityDataAccessor<ItemStack> sk$itemData() {
		throw new AssertionError();
	}

	/** Null when nobody threw the item. */
	@Accessor("thrower")
	EntityReference<Entity> sk$getThrower();

	@Accessor("age")
	void sk$setAge(int age);
}
