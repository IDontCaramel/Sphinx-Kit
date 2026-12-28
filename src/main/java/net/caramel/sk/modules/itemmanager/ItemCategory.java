package net.caramel.sk.modules.itemmanager;

import net.fabricmc.fabric.api.tag.convention.v2.ConventionalItemTags;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Groups of items whose death drops can be reserved for their owner. They are defined by tags, so tagged items from other mods count. */
public enum ItemCategory {
	ARMOR(ConventionalItemTags.HUMANOID_ARMORS, ConventionalItemTags.SHIELD_TOOLS),
	TOOLS(ItemTags.PICKAXES, ItemTags.AXES, ItemTags.SHOVELS, ItemTags.HOES, ConventionalItemTags.MINING_TOOL_TOOLS,
			ConventionalItemTags.SHEAR_TOOLS, ConventionalItemTags.BRUSH_TOOLS, ConventionalItemTags.FISHING_ROD_TOOLS,
			ConventionalItemTags.IGNITER_TOOLS, ConventionalItemTags.WRENCH_TOOLS),
	/** Includes axes, which are also tools. */
	WEAPONS(ItemTags.SWORDS, ItemTags.SPEARS, ItemTags.AXES, ConventionalItemTags.MELEE_WEAPON_TOOLS, ConventionalItemTags.RANGED_WEAPON_TOOLS),
	FOOD(ConventionalItemTags.FOODS),
	POTIONS(ConventionalItemTags.POTIONS);

	static final Set<String> IDS = Arrays.stream(values()).map(ItemCategory::id).collect(Collectors.toUnmodifiableSet());

	private final List<TagKey<Item>> tags;

	@SafeVarargs
	ItemCategory(TagKey<Item>... tags) {
		this.tags = List.of(tags);
	}

	/** The name used in commands and settings, for example {@code armor}. */
	public String id() {
		return name().toLowerCase(Locale.ROOT);
	}

	public boolean contains(ItemStack stack) {
		// No tag covers elytra.
		if (this == ARMOR && stack.has(DataComponents.GLIDER)) return true;
		for (int i = 0; i < tags.size(); i++) {
			if (stack.is(tags.get(i))) return true;
		}
		return false;
	}
}
