package net.caramel.sphinx.modules.locksmith;

import net.caramel.sphinx.MinecraftBootstrap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.ToIntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShopInventoryOpsTest {
	@BeforeAll
	static void bootstrap() {
		MinecraftBootstrap.run();
	}

	/** A delivery with a cap on logs, counted from the buyer's inventory when asked. */
	private static final class CappedLogs implements ShopInventoryOps.Delivery {
		final SimpleContainer buyer;
		final int cap;
		final List<ItemStack> dropped = new ArrayList<>();

		CappedLogs(SimpleContainer buyer, int cap) {
			this.buyer = buyer;
			this.cap = cap;
		}

		@Override
		public OptionalInt allowance(ItemStack sold) {
			if (!sold.is(Items.OAK_LOG)) return OptionalInt.empty();
			return OptionalInt.of((int) Math.max(0, Math.min(sold.getCount(), cap - count(buyer, Items.OAK_LOG))));
		}

		@Override
		public void overflow(ItemStack excess) {
			dropped.add(excess.copy());
		}

		int droppedCount() {
			return dropped.stream().mapToInt(ItemStack::getCount).sum();
		}
	}

	private static int count(SimpleContainer container, Item item) {
		return container.countItem(item);
	}

	private static ShopRecord shop(Item price, int amount) {
		return new ShopRecord(UUID.randomUUID(), Level.OVERWORLD, BlockPos.ZERO, price, amount);
	}

	private static SimpleContainer chestWith(ItemStack stock) {
		SimpleContainer chest = new SimpleContainer(27);
		chest.setItem(0, stock);
		return chest;
	}

	@Test
	void partialRoomDeliversWhatFitsAndDropsTheRestOnce() {
		SimpleContainer buyer = new SimpleContainer(36);
		buyer.setItem(0, new ItemStack(Items.DIAMOND, 2));
		buyer.setItem(1, new ItemStack(Items.OAK_LOG, 14));
		CappedLogs delivery = new CappedLogs(buyer, 16);
		SimpleContainer chest = chestWith(new ItemStack(Items.OAK_LOG, 5));
		assertTrue(ShopInventoryOps.purchaseSlot(buyer, chest, shop(Items.DIAMOND, 2), 0, delivery));
		assertEquals(16, count(buyer, Items.OAK_LOG));
		assertEquals(3, delivery.droppedCount());
		assertEquals(0, count(buyer, Items.DIAMOND));
		assertTrue(chest.getItem(0).is(Items.DIAMOND) && chest.getItem(0).getCount() == 2, "paid once");
	}

	@Test
	void zeroCapDropsTheWholePurchase() {
		SimpleContainer buyer = new SimpleContainer(36);
		buyer.setItem(0, new ItemStack(Items.DIAMOND, 2));
		CappedLogs delivery = new CappedLogs(buyer, 0);
		assertTrue(ShopInventoryOps.purchaseSlot(buyer, chestWith(new ItemStack(Items.OAK_LOG, 5)), shop(Items.DIAMOND, 2), 0, delivery));
		assertEquals(0, count(buyer, Items.OAK_LOG));
		assertEquals(5, delivery.droppedCount());
	}

	@Test
	void fullInventoryWithACapStillDeliversThroughOverflow() {
		SimpleContainer buyer = new SimpleContainer(3);
		buyer.setItem(0, new ItemStack(Items.DIAMOND, 2));
		buyer.setItem(1, new ItemStack(Items.DIRT, 64));
		buyer.setItem(2, new ItemStack(Items.DIRT, 64));
		CappedLogs delivery = new CappedLogs(buyer, 64);
		assertTrue(ShopInventoryOps.purchaseSlot(buyer, chestWith(new ItemStack(Items.OAK_LOG, 5)), shop(Items.DIAMOND, 2), 0, delivery));
		assertEquals(5, count(buyer, Items.OAK_LOG), "the slot freed by payment takes the logs");
		assertEquals(0, delivery.droppedCount());
	}

	@Test
	void paymentInTheCappedItemFreesAllowance() {
		SimpleContainer buyer = new SimpleContainer(36);
		buyer.setItem(0, new ItemStack(Items.OAK_LOG, 16));
		CappedLogs delivery = new CappedLogs(buyer, 16);
		SimpleContainer chest = chestWith(new ItemStack(Items.OAK_LOG, 4));
		assertTrue(ShopInventoryOps.purchaseSlot(buyer, chest, shop(Items.OAK_LOG, 4), 0, delivery));
		assertEquals(16, count(buyer, Items.OAK_LOG));
		assertEquals(0, delivery.droppedCount());
	}

	@Test
	void insufficientFundsChangeNothing() {
		SimpleContainer buyer = new SimpleContainer(36);
		buyer.setItem(0, new ItemStack(Items.DIAMOND, 1));
		CappedLogs delivery = new CappedLogs(buyer, 0);
		SimpleContainer chest = chestWith(new ItemStack(Items.OAK_LOG, 5));
		assertFalse(ShopInventoryOps.purchaseSlot(buyer, chest, shop(Items.DIAMOND, 2), 0, delivery));
		assertEquals(1, count(buyer, Items.DIAMOND));
		assertTrue(chest.getItem(0).is(Items.OAK_LOG) && chest.getItem(0).getCount() == 5);
		assertTrue(delivery.dropped.isEmpty());
	}

	@Test
	void withoutALimitAFullInventoryStillRefuses() {
		SimpleContainer buyer = new SimpleContainer(2);
		buyer.setItem(0, new ItemStack(Items.DIAMOND, 3));
		buyer.setItem(1, new ItemStack(Items.DIRT, 64));
		SimpleContainer chest = chestWith(new ItemStack(Items.OAK_LOG, 5));
		assertFalse(ShopInventoryOps.purchaseSlot(buyer, chest, shop(Items.DIAMOND, 2), 0, ShopInventoryOps.Delivery.UNLIMITED));
		assertEquals(3, count(buyer, Items.DIAMOND));
		assertEquals(5, chest.getItem(0).getCount());
	}

	@Test
	void deliveredPlusDroppedEqualsStock() {
		ToIntFunction<Integer> dropped = cap -> {
			SimpleContainer buyer = new SimpleContainer(36);
			buyer.setItem(0, new ItemStack(Items.DIAMOND, 2));
			CappedLogs delivery = new CappedLogs(buyer, cap);
			ShopInventoryOps.purchaseSlot(buyer, chestWith(new ItemStack(Items.OAK_LOG, 64)), shop(Items.DIAMOND, 2), 0, delivery);
			assertEquals(64, count(buyer, Items.OAK_LOG) + delivery.droppedCount(), "cap " + cap);
			return delivery.droppedCount();
		};
		assertEquals(64, dropped.applyAsInt(0));
		assertEquals(54, dropped.applyAsInt(10));
		assertEquals(0, dropped.applyAsInt(64));
	}
}
