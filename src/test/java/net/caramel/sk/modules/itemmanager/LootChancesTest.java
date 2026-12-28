package net.caramel.sk.modules.itemmanager;

import com.mojang.serialization.JsonOps;
import net.caramel.sk.MinecraftBootstrap;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootTable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LootChancesTest {
	private static final Identifier DIAMOND = Identifier.parse("minecraft:diamond");
	private static final Identifier EMERALD = Identifier.parse("minecraft:emerald");

	@BeforeAll
	static void bootstrap() {
		MinecraftBootstrap.run();
	}

	private static List<ItemStack> loot(net.minecraft.world.item.Item... items) {
		return Arrays.stream(items).map(ItemStack::new).toList();
	}

	@Test
	void originalOddsIncludeNestedVanillaVaultPools() {
		var registries = VanillaRegistries.createReloadableLookup(VanillaRegistries.createWorldLookup());
		Identifier core = Identifier.parse("minecraft:heavy_core");
		String original = LootOdds.describe(registries, core);
		assertTrue(original.contains("chests/trial_chambers/reward_ominous — 7.5%"), original);
		var vault = registries.lookupOrThrow(Registries.LOOT_TABLE).getOrThrow(ResourceKey.create(Registries.LOOT_TABLE,
				Identifier.parse("minecraft:chests/trial_chambers/reward_ominous"))).value();
		assertNotSame(vault, TargetedLoot.select(vault, registries, core));
		assertSame(vault, TargetedLoot.select(vault, registries, Identifier.parse("minecraft:bedrock")));
		Identifier book = Identifier.parse("minecraft:book");
		Identifier enchanted = Identifier.parse("minecraft:enchanted_book");
		assertSame(vault, TargetedLoot.select(vault, registries, book));
		assertNotSame(vault, TargetedLoot.select(vault, registries, enchanted));
		assertFalse(LootOdds.describe(registries, book).contains("reward_ominous —"));
		assertTrue(LootOdds.describe(registries, enchanted).contains("reward_ominous — 16.5517%"));
		Identifier crossbow = Identifier.parse("minecraft:crossbow");
		String odds = LootOdds.describe(registries, crossbow);
		assertTrue(odds.contains("pillager_outpost — 50%"), odds);
		assertTrue(odds.contains("reward_ominous — 11.0345%"), odds);
		assertFalse(odds.contains("minecraft:equipment/"));
		var outpost = registries.lookupOrThrow(Registries.LOOT_TABLE).getOrThrow(ResourceKey.create(Registries.LOOT_TABLE,
				Identifier.parse("minecraft:chests/pillager_outpost"))).value();
		var ops = registries.createSerializationContext(JsonOps.INSTANCE);
		var before = LootTable.DIRECT_CODEC.encodeStart(ops, outpost).getOrThrow().getAsJsonObject().getAsJsonArray("pools");
		var selected = TargetedLoot.select(outpost, registries, crossbow);
		var after = LootTable.DIRECT_CODEC.encodeStart(ops, selected).getOrThrow().getAsJsonObject().getAsJsonArray("pools");
		assertEquals(1, after.get(0).getAsJsonObject().get("rolls").getAsInt());
		assertEquals(before.size(), after.size());
		for (int i = 1; i < before.size(); i++) assertEquals(before.get(i), after.get(i));
	}

	@Test
	void percentIsAbsoluteWhetherOrNotTheOriginalRollContainsTheItem() {
		for (double percent : new double[]{0, 1, 7.5, 50, 100}) {
			var rules = Map.of(DIAMOND, ItemRule.DEFAULT.withChance(percent));
			for (var first : List.of(loot(Items.DIRT), loot(Items.DIAMOND))) {
				int hits = 0;
				for (int i = 0; i < 1000; i++) {
					double draw = i / 1000.0;
					var result = LootChances.applyRules(first, rules, id -> true, () -> draw, id -> loot(Items.DIAMOND));
					if (result.stream().anyMatch(stack -> stack.is(Items.DIAMOND))) hits++;
				}
				assertEquals((int) (percent * 10), hits);
			}
		}
	}

	@Test
	void competingItemsEachGetTheirOwnAttempts() {
		Map<Identifier, Integer> attempts = new HashMap<>();
		var rules = Map.of(DIAMOND, ItemRule.DEFAULT.withChance(100), EMERALD, new ItemRule(1, 2, OptionalInt.empty(), true));
		LootChances.applyRules(List.of(), rules, id -> true, () -> 0, id -> {
			attempts.merge(id, 1, Integer::sum);
			return List.of();
		});
		assertEquals(Map.of(DIAMOND, 99, EMERALD, 1), attempts);
	}

	@Test
	void aMissStaysRemovedWhenAnotherItemRerolls() {
		var rules = Map.of(DIAMOND, ItemRule.DEFAULT.withChance(0), EMERALD, ItemRule.DEFAULT.withChance(100));
		var result = LootChances.applyRules(loot(Items.DIAMOND), rules, id -> true, () -> 0, id -> loot(Items.DIAMOND, Items.EMERALD));
		assertEquals(List.of(Items.EMERALD), result.stream().map(ItemStack::getItem).toList());
		var unrelated = loot(Items.DIRT);
		assertSame(unrelated, LootChances.applyRules(unrelated, rules, id -> false, () -> 0, id -> {
			throw new AssertionError("Ineligible table rerolled");
		}));
	}

	@Test
	void stopsAtTheItemOrWhenTriesRunOut() {
		List<ItemStack> dirt = loot(Items.DIRT);
		List<ItemStack> diamond = loot(Items.DIAMOND);
		assertSame(diamond, LootChances.retry(dirt, Map.of(DIAMOND, 3.0), () -> 0, id -> diamond));
		Deque<List<ItemStack>> late = new ArrayDeque<>(List.of(dirt, dirt, diamond));
		assertSame(dirt, LootChances.retry(dirt, Map.of(DIAMOND, 3.0), () -> 0, id -> late.pop()));
		assertEquals(1, late.size(), "chance 3 is the original roll and two more");
	}

	@Test
	void boostedItemsDoNotCompete() {
		Map<Identifier, Double> boosted = Map.of(DIAMOND, 2.0, EMERALD, 2.0);
		List<ItemStack> diamond = loot(Items.DIAMOND);
		List<ItemStack> both = loot(Items.EMERALD, Items.DIAMOND);
		assertSame(both, LootChances.retry(diamond, boosted, () -> 0, id -> both));
		List<ItemStack> added = LootChances.retry(diamond, boosted, () -> 0, id -> loot(Items.EMERALD, Items.DIRT));
		assertEquals(List.of(Items.DIAMOND, Items.EMERALD), added.stream().map(ItemStack::getItem).toList());
	}

	@Test
	void triesMatchTheDocumentedOdds() {
		RandomSource random = RandomSource.create(42);
		int found = 0;
		for (int i = 0; i < 20_000; i++) {
			List<ItemStack> first = random.nextDouble() < 0.075 ? loot(Items.DIAMOND) : loot(Items.DIRT);
			List<ItemStack> result = LootChances.retry(first, Map.of(DIAMOND, 10.0), random::nextDouble,
					id -> random.nextDouble() < 0.075 ? loot(Items.DIAMOND) : loot(Items.DIRT));
			if (result.getFirst().is(Items.DIAMOND)) found++;
		}
		assertEquals(0.541, found / 20_000.0, 0.02);
	}

	@Test
	void lowChancesRemoveTheItem() {
		List<ItemStack> rolled = loot(Items.DIAMOND, Items.DIRT);
		assertSame(rolled, LootChances.reduce(rolled, Map.of(DIAMOND, 0.5), () -> 0.49));
		List<ItemStack> reduced = LootChances.reduce(rolled, Map.of(DIAMOND, 0.5), () -> 0.5);
		assertEquals(1, reduced.size());
		assertSame(rolled.get(1), reduced.getFirst());
	}

	@Test
	void blockedUnpredictedItemAddedDuringRetryIsStillRemoved() {
		var rules = Map.of(DIAMOND, ItemRule.DEFAULT.withChance(0), EMERALD, ItemRule.DEFAULT.withChance(100));
		var result = LootChances.applyRules(loot(Items.DIRT), rules, EMERALD::equals, () -> 0,
				id -> loot(Items.DIAMOND, Items.EMERALD));
		assertEquals(List.of(Items.EMERALD), result.stream().map(ItemStack::getItem).toList());
	}
}
