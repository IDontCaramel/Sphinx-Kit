package net.caramel.sphinx.modules.itemmanager;

import net.caramel.sphinx.MinecraftBootstrap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LootScalingTest {
	private static final Identifier DIAMOND = Identifier.parse("minecraft:diamond");

	@BeforeAll
	static void bootstrap() {
		MinecraftBootstrap.run();
	}

	@AfterEach
	void off() {
		ItemManagerModule.publish(ItemManagerSettings.DEFAULT);
	}

	/** A random source that returns {@code value} and counts how often it was asked. */
	private record Draws(double value, AtomicInteger count) implements DoubleSupplier {
		Draws(double value) {
			this(value, new AtomicInteger());
		}

		@Override
		public double getAsDouble() {
			count.incrementAndGet();
			return value;
		}
	}

	@Test
	void halfRateRoundsByChance() {
		Draws never = new Draws(0.0);
		assertEquals(2, LootScaling.scaledCount(4, 0.5, never));
		assertEquals(0, never.count().get(), "exact results draw nothing");
		assertEquals(2, LootScaling.scaledCount(3, 0.5, new Draws(0.49)));
		assertEquals(1, LootScaling.scaledCount(3, 0.5, new Draws(0.5)));
		assertEquals(1, LootScaling.scaledCount(1, 0.5, new Draws(0.0)));
		assertEquals(0, LootScaling.scaledCount(1, 0.5, new Draws(0.99)));
	}

	@Test
	void boostsZeroAndLargeRates() {
		Draws draws = new Draws(0.0);
		assertEquals(6, LootScaling.scaledCount(4, 1.5, draws));
		assertEquals(0, LootScaling.scaledCount(64, 0.0, draws));
		assertEquals(5, LootScaling.scaledCount(5, 1.0, draws));
		assertEquals(6400, LootScaling.scaledCount(64, 100.0, draws));
		assertEquals(0, draws.count().get());
		assertEquals(8, LootScaling.scaledCount(3, 2.5, new Draws(0.4)));
		assertEquals(7, LootScaling.scaledCount(3, 2.5, new Draws(0.6)));
	}

	@Test
	void fractionalRatesAverageOut() {
		RandomSource random = RandomSource.create(42);
		long total = 0;
		for (int i = 0; i < 100_000; i++) total += LootScaling.scaledCount(1, 0.3, random::nextDouble);
		assertEquals(30_000, total, 600);
	}

	@Test
	void splitsAtStackSizeAndKeepsComponents() {
		ItemStack named = new ItemStack(Items.DIAMOND, 64);
		named.set(DataComponents.CUSTOM_NAME, Component.literal("shiny"));
		List<ItemStack> out = new ArrayList<>();
		LootScaling.emit(named, 6400, out::add);
		assertEquals(100, out.size());
		assertTrue(out.stream().allMatch(stack -> stack.getCount() == 64 && ItemStack.isSameItemSameComponents(stack, named)));

		List<ItemStack> swords = new ArrayList<>();
		LootScaling.emit(new ItemStack(Items.DIAMOND_SWORD), 3, swords::add);
		assertEquals(3, swords.size());
	}

	@Test
	void scalesOnlyRuledItemsAndLeavesStoredContentsAlone() {
		ItemManagerModule.publish(ItemManagerSettings.DEFAULT.with(DIAMOND, rule -> rule.withRate(2)));
		ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
		shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND, 5))));
		List<ItemStack> drops = List.of(new ItemStack(Items.DIAMOND, 3), new ItemStack(Items.DIRT, 3), shulker);
		List<ItemStack> scaled = LootScaling.scale(drops, RandomSource.create(1));
		assertEquals(6, scaled.get(0).getCount());
		assertEquals(3, scaled.get(1).getCount());
		assertSame(shulker, scaled.get(2));
		assertEquals(1.0, LootScaling.rateFor(ItemManagerModule.settings(), new ItemStack(Items.DIAMOND_ORE)), "Silk Touch ore keeps its own rule");
	}

	@Test
	void noRuleReturnsTheSameListWithoutDraws() {
		List<ItemStack> drops = List.of(new ItemStack(Items.DIAMOND, 3));
		RandomSource random = RandomSource.create(7);
		long expected = RandomSource.create(7).nextLong();
		assertSame(drops, LootScaling.scale(drops, random));
		assertEquals(expected, random.nextLong(), "the random sequence is untouched");
		ItemManagerModule.publish(ItemManagerSettings.DEFAULT.with(Identifier.parse("minecraft:dirt"), rule -> rule.withLimit(OptionalInt.of(3))));
		assertSame(drops, LootScaling.scale(drops, random));
		assertSame(drops, LootScaling.splitForContainer(drops, random).ordinary());
		Consumer<ItemStack> output = stack -> {};
		assertSame(output, LootScaling.scale(output, random));
	}

	@Test
	void containerBonusFillsOnlyFreeCapacity() {
		ItemManagerModule.publish(ItemManagerSettings.DEFAULT.with(DIAMOND, rule -> rule.withRate(4)));
		LootScaling.ContainerLoot loot = LootScaling.splitForContainer(List.of(new ItemStack(Items.DIAMOND, 40)), RandomSource.create(1));
		assertEquals(40, loot.ordinary().stream().mapToInt(ItemStack::getCount).sum());
		assertEquals(120, loot.bonus().stream().mapToInt(ItemStack::getCount).sum());

		SimpleContainer chest = new SimpleContainer(3);
		chest.setItem(0, new ItemStack(Items.DIAMOND, 40));
		chest.setItem(1, new ItemStack(Items.STONE, 64));
		LootScaling.placeBonus(chest, loot.bonus());
		assertEquals(64, chest.getItem(0).getCount());
		assertEquals(64, chest.getItem(1).getCount(), "stored items are never replaced");
		assertTrue(chest.getItem(1).is(Items.STONE));
		assertEquals(64, chest.getItem(2).getCount(), "the 32 bonus diamonds that do not fit are not generated");
	}

	@Test
	void reducedContainerLootHasNoBonus() {
		ItemManagerModule.publish(ItemManagerSettings.DEFAULT.with(DIAMOND, rule -> rule.withRate(0.5)));
		LootScaling.ContainerLoot loot = LootScaling.splitForContainer(List.of(new ItemStack(Items.DIAMOND, 4)), RandomSource.create(1));
		assertEquals(2, loot.ordinary().stream().mapToInt(ItemStack::getCount).sum());
		assertTrue(loot.bonus().isEmpty());
	}
}
