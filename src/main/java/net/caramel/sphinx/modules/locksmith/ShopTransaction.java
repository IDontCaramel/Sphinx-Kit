package net.caramel.sphinx.modules.locksmith;

import net.caramel.sphinx.core.ItemAllowance;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import java.util.OptionalInt;

public final class ShopTransaction {
	private ShopTransaction() {
	}

	public static boolean purchase(ServerPlayer buyer, ShopRecord record, int chestSlot) {
		ServerLevel world = buyer.level();
		if (!world.dimension().equals(record.worldKey())) {
			return false;
		}

		BlockEntity blockEntity = world.getBlockEntity(record.pos());
		if (!(blockEntity instanceof ChestBlockEntity chest)) {
			ShopStorage.get(world).removeShop(record.worldKey(), record.pos());
			return false;
		}

		return ShopInventoryOps.purchaseSlot(buyer.getInventory(), chest, record, chestSlot, new ShopInventoryOps.Delivery() {
			@Override
			public OptionalInt allowance(ItemStack sold) {
				return ItemAllowance.allowedUnits(buyer, sold);
			}

			@Override
			public void overflow(ItemStack excess) {
				// At the buyer's feet with no throw, so paid items never fly over a ledge.
				ItemEntity entity = new ItemEntity(world, buyer.getX(), buyer.getY(), buyer.getZ(), excess, 0, 0, 0);
				entity.setDefaultPickUpDelay();
				world.addFreshEntity(entity);
			}
		});
	}
}
