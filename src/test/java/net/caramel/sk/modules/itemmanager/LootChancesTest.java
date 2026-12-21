package net.caramel.sk.modules.itemmanager;

import net.caramel.sk.MinecraftBootstrap;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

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
	void stopsAtTheItemOrWhenTriesRunOut() {
		List<ItemStack> dirt = loot(Items.DIRT);
		List<ItemStack> diamond = loot(Items.DIAMOND);
		assertSame(diamond, LootChances.retry(dirt, Map.of(DIAMOND, 3.0), () -> 0, new ArrayDeque<>(List.of(dirt, diamond))::pop));
		Deque<List<ItemStack>> late = new ArrayDeque<>(List.of(dirt, dirt, diamond));
		assertSame(dirt, LootChances.retry(dirt, Map.of(DIAMOND, 3.0), () -> 0, late::pop));
		assertEquals(1, late.size(), "chance 3 is the original roll and two more");
	}

	@Test
	void boostedItemsDoNotCompete() {
		Map<Identifier, Double> boosted = Map.of(DIAMOND, 3.0, EMERALD, 3.0);
		List<ItemStack> diamond = loot(Items.DIAMOND);
		List<ItemStack> both = loot(Items.EMERALD, Items.DIAMOND);
		assertSame(both, LootChances.retry(diamond, boosted, () -> 0, new ArrayDeque<>(List.of(both))::pop));
		List<ItemStack> added = LootChances.retry(diamond, boosted, () -> 0, new ArrayDeque<>(List.of(loot(Items.EMERALD, Items.DIRT)))::pop);
		assertEquals(List.of(Items.DIAMOND, Items.EMERALD), added.stream().map(ItemStack::getItem).toList());
	}

	@Test
	void triesMatchTheDocumentedOdds() {
		RandomSource random = RandomSource.create(42);
		int found = 0;
		for (int i = 0; i < 20_000; i++) {
			List<ItemStack> first = random.nextDouble() < 0.075 ? loot(Items.DIAMOND) : loot(Items.DIRT);
			List<ItemStack> result = LootChances.retry(first, Map.of(DIAMOND, 10.0), random::nextDouble,
					() -> random.nextDouble() < 0.075 ? loot(Items.DIAMOND) : loot(Items.DIRT));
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
}
