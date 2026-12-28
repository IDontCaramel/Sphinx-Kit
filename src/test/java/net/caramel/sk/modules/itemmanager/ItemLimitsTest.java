package net.caramel.sk.modules.itemmanager;

import net.caramel.sk.MinecraftBootstrap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantments;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemLimitsTest {
	private static final Identifier DIAMOND = Identifier.parse("minecraft:diamond");
	private static final Identifier PLANKS = Identifier.parse("minecraft:oak_planks");
	private static final Identifier SWORD = Identifier.parse("minecraft:diamond_sword");

	@BeforeAll
	static void bootstrap() {
		MinecraftBootstrap.run();
	}

	@AfterEach
	void resetModule() {
		ItemManagerModule.publish(ItemManagerSettings.DEFAULT);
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

	private static long[] count(ItemManagerSettings settings, ItemLimits.CapTable caps, ItemStack... stacks) {
		long[] counts = new long[caps.size()];
		for (ItemStack stack : stacks) ItemLimits.countInto(stack, 1L, caps, settings, counts);
		return counts;
	}

	private static long countOf(ItemManagerSettings settings, Item item, ItemStack... stacks) {
		ItemLimits.CapTable caps = ItemLimits.CapTable.build(settings);
		int idx = caps.indexOf(item);
		return idx < 0 ? 0L : count(settings, caps, stacks)[idx];
	}

	private static long[] perUnit(ItemStack stack, ItemLimits.CapTable caps, ItemManagerSettings settings) {
		long[] counts = new long[caps.size()];
		ItemLimits.countOneUnit(stack, caps, settings, counts);
		return counts;
	}

	@Test
	void simpleOfferTakesWhatTheCapAllows() {
		ItemManagerSettings settings = settings(true, true);
		ItemLimits.CapTable caps = ItemLimits.CapTable.build(settings);
		long[] held = count(settings, caps, new ItemStack(Items.DIAMOND, 14));
		long[] perUnit = perUnit(new ItemStack(Items.DIAMOND, 8), caps, settings);
		assertEquals(2, ItemLimits.allowedUnits(8, perUnit, held, caps));
		assertEquals(0, ItemLimits.allowedUnits(8, perUnit, count(settings, caps, new ItemStack(Items.DIAMOND, 20)), caps), "over a lowered cap");
		assertEquals(0, ItemLimits.allowedUnits(4, perUnit(new ItemStack(Items.OAK_PLANKS, 4), caps, settings), new long[caps.size()], caps));
	}

	@Test
	void uncappedItemsAreNotGoverned() {
		ItemManagerSettings settings = settings(true, true);
		ItemLimits.CapTable caps = ItemLimits.CapTable.build(settings);
		assertFalse(ItemLimits.countOneUnit(new ItemStack(Items.DIRT, 64), caps, settings, new long[caps.size()]));
	}

	@Test
	void storageSwitchesControlNestedCounting() {
		ItemStack shulker = shulkerWith(new ItemStack(Items.DIAMOND, 10), bundleWith(new ItemStack(Items.DIAMOND, 3)));
		assertEquals(13L, countOf(settings(true, true), Items.DIAMOND, shulker));
		assertEquals(10L, countOf(settings(false, true), Items.DIAMOND, shulker));
		assertEquals(0L, countOf(settings(true, false), Items.DIAMOND, shulker), "an excluded shulker hides its whole subtree");
		assertEquals(0L, countOf(settings(false, false), Items.DIAMOND, shulker));
		assertEquals(3L, countOf(settings(true, false), Items.DIAMOND, bundleWith(new ItemStack(Items.DIAMOND, 3))));
	}

	@Test
	void singleItemRoomMatchesFullCountsAcrossStorageSettings() {
		ItemStack boxes = shulkerWith(new ItemStack(Items.DIAMOND, 3), bundleWith(new ItemStack(Items.DIAMOND, 2)));
		boxes.setCount(2);
		for (boolean bundles : List.of(true, false)) {
			for (boolean shulkers : List.of(true, false)) {
				ItemManagerSettings settings = settings(bundles, shulkers);
				long held = countOf(settings, Items.DIAMOND, boxes);
				for (int cap : List.of(1, 6, 9, 10, 16, Integer.MAX_VALUE)) {
					assertEquals(Math.max(0, cap - held), ItemLimits.remaining(boxes, Items.DIAMOND, cap, settings));
				}
			}
		}
	}

	@Test
	void filledContainerMovesWholeOrNotAtAll() {
		ItemManagerSettings settings = settings(true, true);
		ItemLimits.CapTable caps = ItemLimits.CapTable.build(settings);
		ItemStack box = shulkerWith(new ItemStack(Items.DIAMOND, 10));
		long[] perUnit = perUnit(box, caps, settings);
		assertEquals(1, ItemLimits.allowedUnits(1, perUnit, count(settings, caps, new ItemStack(Items.DIAMOND, 6)), caps));
		assertEquals(0, ItemLimits.allowedUnits(1, perUnit, count(settings, caps, new ItemStack(Items.DIAMOND, 7)), caps));
		ItemManagerSettings noShulkers = settings(true, false);
		ItemLimits.CapTable noShulkerCaps = ItemLimits.CapTable.build(noShulkers);
		assertEquals(1, ItemLimits.allowedUnits(1, perUnit(box, noShulkerCaps, noShulkers), new long[noShulkerCaps.size()], noShulkerCaps));
	}

	@Test
	void countsAreUnchangedByMovingBetweenCountedPlaces() {
		ItemManagerSettings settings = settings(true, true);
		ItemLimits.CapTable caps = ItemLimits.CapTable.build(settings);
		assertArrayEquals(count(settings, caps, new ItemStack(Items.DIAMOND, 12)),
				count(settings, caps, new ItemStack(Items.DIAMOND, 5), new ItemStack(Items.DIAMOND, 7)));
		assertArrayEquals(count(settings, caps, new ItemStack(Items.DIAMOND, 12)),
				count(settings, caps, shulkerWith(new ItemStack(Items.DIAMOND, 12))));
	}

	@Test
	void anvilBlocksAddedAndRaisedEnchantmentsAboveRuleLimits() {
		var enchantments = VanillaRegistries.createWorldLookup().lookupOrThrow(Registries.ENCHANTMENT);
		var sharpness = enchantments.getOrThrow(Enchantments.SHARPNESS);
		var unbreaking = enchantments.getOrThrow(Enchantments.UNBREAKING);
		var mending = enchantments.getOrThrow(Enchantments.MENDING);

		// All enchanting blocked on diamond_sword
		ItemManagerModule.publish(ItemManagerSettings.DEFAULT.with(SWORD, rule -> rule.withEnchant(false)));
		ItemStack sharp3 = new ItemStack(Items.DIAMOND_SWORD);
		sharp3.enchant(sharpness, 3);
		ItemStack sharp3Unb1 = sharp3.copy();
		sharp3Unb1.enchant(unbreaking, 1);
		ItemStack sharp4 = new ItemStack(Items.DIAMOND_SWORD);
		sharp4.enchant(sharpness, 4);
		ItemStack sharp3Mend1 = sharp3.copy();
		sharp3Mend1.enchant(mending, 1);
		ItemStack sharp1 = new ItemStack(Items.DIAMOND_SWORD);
		sharp1.enchant(sharpness, 1);

		assertFalse(EnchantRules.blocksAnvil(sharp3, sharp3));
		assertFalse(EnchantRules.blocksAnvil(sharp3Unb1, sharp3), "a repair that keeps or loses levels");
		assertTrue(EnchantRules.blocksAnvil(sharp3, sharp4));
		assertTrue(EnchantRules.blocksAnvil(sharp3, sharp3Mend1));
		assertTrue(EnchantRules.blocksAnvil(new ItemStack(Items.DIAMOND_SWORD), sharp1));

		// Sharpness capped at level 3
		ItemManagerModule.publish(ItemManagerSettings.DEFAULT.with(SWORD,
				rule -> rule.withMaxLevel(Enchantments.SHARPNESS.identifier(), OptionalInt.of(3))));
		ItemStack sharp5 = new ItemStack(Items.DIAMOND_SWORD);
		sharp5.enchant(sharpness, 5);
		assertFalse(EnchantRules.blocksAnvil(sharp1, sharp3), "up to the limit");
		assertTrue(EnchantRules.blocksAnvil(sharp3, sharp4));
		assertFalse(EnchantRules.blocksAnvil(sharp5, sharp5), "an existing level over the limit stays");
	}

	@Test
	void capTableAndSinglePassCountingMatchMapCounting() {
		ItemManagerSettings settings = settings(true, true);
		ItemLimits.CapTable table = ItemLimits.CapTable.build(settings);
		ItemStack emptyBundle = new ItemStack(Items.BUNDLE);
		ItemStack emptyShulker = new ItemStack(Items.SHULKER_BOX);
		ItemStack filledShulker = shulkerWith(new ItemStack(Items.DIAMOND, 4), bundleWith(new ItemStack(Items.DIAMOND, 2)));
		ItemStack dirt = new ItemStack(Items.DIRT, 64);

		long[] counts = new long[table.size()];
		assertFalse(ItemLimits.countAndCheckSnapshot(dirt, table, settings, counts));
		assertTrue(ItemLimits.countAndCheckSnapshot(emptyBundle, table, settings, counts), "empty bundle must snapshot in case items enter it");
		assertTrue(ItemLimits.countAndCheckSnapshot(emptyShulker, table, settings, counts), "empty shulker must snapshot");
		assertTrue(ItemLimits.countAndCheckSnapshot(filledShulker, table, settings, counts));
		assertEquals(6L, counts[table.indexOf(Items.DIAMOND)]);

		assertFalse(ItemLimits.containsAnyCapped(dirt, table, settings));
		assertTrue(ItemLimits.containsAnyCapped(filledShulker, table, settings));
		assertFalse(ItemLimits.containsAnyCapped(filledShulker, table, settings(true, false)));
		assertTrue(ItemLimits.mayGainFromUncountedContainer(filledShulker, settings(true, false)));
		assertFalse(ItemLimits.mayGainFromUncountedContainer(filledShulker, settings(true, true)));
	}
}
