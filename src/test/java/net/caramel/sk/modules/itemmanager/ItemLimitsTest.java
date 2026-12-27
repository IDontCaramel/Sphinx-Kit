package net.caramel.sk.modules.itemmanager;

import net.caramel.sk.MinecraftBootstrap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemLimitsTest {
	private static final Identifier DIAMOND = Identifier.parse("minecraft:diamond");
	private static final Identifier PLANKS = Identifier.parse("minecraft:oak_planks");

	@BeforeAll
	static void bootstrap() {
		MinecraftBootstrap.run();
	}

	private static ItemManagerSettings settings(boolean bundles, boolean shulkers) {
		return new ItemManagerSettings(bundles, shulkers, Set.of(), Map.of(
				DIAMOND, ItemRule.DEFAULT.withLimit(OptionalInt.of(16)),
				PLANKS, ItemRule.DEFAULT.withLimit(OptionalInt.of(0))));
	}

	private static ItemStack shulkerWith(ItemStack... contents) {
		ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
		shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
		return shulker;
	}

	private static ItemStack bundleWith(ItemStack contents) {
		ItemStack bundle = new ItemStack(Items.BUNDLE);
		bundle.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(ItemStackTemplate.fromNonEmptyStack(contents))));
		return bundle;
	}

	private static Map<Item, Long> count(ItemManagerSettings settings, ItemStack... stacks) {
		Map<Item, Long> counts = new IdentityHashMap<>();
		for (ItemStack stack : stacks) ItemLimits.addContents(stack, 1, ItemLimits.caps(settings), settings, counts);
		return counts;
	}

	@Test
	void simpleOfferTakesWhatTheCapAllows() {
		ItemManagerSettings settings = settings(true, true);
		Map<Item, Integer> caps = ItemLimits.caps(settings);
		Map<Item, Long> held = count(settings, new ItemStack(Items.DIAMOND, 14));
		Map<Item, Long> perUnit = ItemLimits.perUnit(new ItemStack(Items.DIAMOND, 8), caps, settings);
		assertEquals(2, ItemLimits.allowedUnits(8, perUnit, held, caps));
		assertEquals(0, ItemLimits.allowedUnits(8, perUnit, count(settings, new ItemStack(Items.DIAMOND, 20)), caps), "over a lowered cap");
		assertEquals(0, ItemLimits.allowedUnits(4, ItemLimits.perUnit(new ItemStack(Items.OAK_PLANKS, 4), caps, settings), Map.of(), caps));
	}

	@Test
	void uncappedItemsAreNotGoverned() {
		ItemManagerSettings settings = settings(true, true);
		assertTrue(ItemLimits.perUnit(new ItemStack(Items.DIRT, 64), ItemLimits.caps(settings), settings).isEmpty());
	}

	@Test
	void storageSwitchesControlNestedCounting() {
		ItemStack shulker = shulkerWith(new ItemStack(Items.DIAMOND, 10), bundleWith(new ItemStack(Items.DIAMOND, 3)));
		assertEquals(13L, count(settings(true, true), shulker).get(Items.DIAMOND));
		assertEquals(10L, count(settings(false, true), shulker).get(Items.DIAMOND));
		assertFalse(count(settings(true, false), shulker).containsKey(Items.DIAMOND), "an excluded shulker hides its whole subtree");
		assertFalse(count(settings(false, false), shulker).containsKey(Items.DIAMOND));
		assertEquals(3L, count(settings(true, false), bundleWith(new ItemStack(Items.DIAMOND, 3))).get(Items.DIAMOND));
	}

	@Test
	void singleItemRoomMatchesFullCountsAcrossStorageSettings() {
		ItemStack boxes = shulkerWith(new ItemStack(Items.DIAMOND, 3), bundleWith(new ItemStack(Items.DIAMOND, 2)));
		boxes.setCount(2);
		for (boolean bundles : List.of(true, false)) {
			for (boolean shulkers : List.of(true, false)) {
				ItemManagerSettings settings = settings(bundles, shulkers);
				long held = count(settings, boxes).getOrDefault(Items.DIAMOND, 0L);
				for (int cap : List.of(1, 6, 9, 10, 16, Integer.MAX_VALUE)) {
					assertEquals(Math.max(0, cap - held), ItemLimits.remaining(boxes, Items.DIAMOND, cap, settings));
				}
			}
		}
	}

	@Test
	void filledContainerMovesWholeOrNotAtAll() {
		ItemManagerSettings settings = settings(true, true);
		Map<Item, Integer> caps = ItemLimits.caps(settings);
		ItemStack box = shulkerWith(new ItemStack(Items.DIAMOND, 10));
		Map<Item, Long> perUnit = ItemLimits.perUnit(box, caps, settings);
		assertEquals(1, ItemLimits.allowedUnits(1, perUnit, count(settings, new ItemStack(Items.DIAMOND, 6)), caps));
		assertEquals(0, ItemLimits.allowedUnits(1, perUnit, count(settings, new ItemStack(Items.DIAMOND, 7)), caps));
		assertEquals(1, ItemLimits.allowedUnits(1, ItemLimits.perUnit(box, caps, settings(true, false)), Map.of(), caps));
	}

	@Test
	void countsAreUnchangedByMovingBetweenCountedPlaces() {
		ItemManagerSettings settings = settings(true, true);
		assertEquals(count(settings, new ItemStack(Items.DIAMOND, 12)), count(settings, new ItemStack(Items.DIAMOND, 5), new ItemStack(Items.DIAMOND, 7)));
		assertEquals(count(settings, new ItemStack(Items.DIAMOND, 12)), count(settings, shulkerWith(new ItemStack(Items.DIAMOND, 12))));
	}

	@Test
	void enchantComparisonSeesAddedAndRaisedLevels() {
		assertFalse(EnchantRules.exceeds(Map.of("sharpness", 3), Map.of("sharpness", 3), key -> 0));
		assertFalse(EnchantRules.exceeds(Map.of("sharpness", 3, "unbreaking", 1), Map.of("sharpness", 3), key -> 0), "a repair that keeps or loses levels");
		assertTrue(EnchantRules.exceeds(Map.of("sharpness", 3), Map.of("sharpness", 4), key -> 0));
		assertTrue(EnchantRules.exceeds(Map.of("sharpness", 3), Map.of("sharpness", 3, "mending", 1), key -> 0));
		assertTrue(EnchantRules.exceeds(Map.<String, Integer>of(), Map.of("sharpness", 1), key -> 0));
		assertFalse(EnchantRules.exceeds(Map.of("sharpness", 1), Map.of("sharpness", 3), key -> 3), "up to the limit");
		assertTrue(EnchantRules.exceeds(Map.of("sharpness", 3), Map.of("sharpness", 4), key -> 3));
		assertFalse(EnchantRules.exceeds(Map.of("sharpness", 5), Map.of("sharpness", 5), key -> 3), "an existing level over the limit stays");
	}
}
