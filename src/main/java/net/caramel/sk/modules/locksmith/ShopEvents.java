package net.caramel.sk.modules.locksmith;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.caramel.sk.core.Permissions;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import java.util.Optional;
import java.util.UUID;

public final class ShopEvents {
	private ShopEvents() {
	}

	public static void register() {
		UseBlockCallback.EVENT.register(ShopEvents::onUseBlock);
		PlayerBlockBreakEvents.AFTER.register(ShopEvents::afterBlockBreak);
	}

	/** With the module off, only owners and shop admins may open existing shop chests, and nobody can buy. */
	public static void registerProtectionOnly() {
		UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
			if (!(world instanceof ServerLevel serverWorld) || !(player instanceof ServerPlayer serverPlayer)) {
				return InteractionResult.PASS;
			}
			ShopStorage storage = ShopStorage.findDirect(serverWorld.getServer());
			if (storage == null || storage.isEmpty()) return InteractionResult.PASS;
			BlockPos pos = hitResult.getBlockPos();
			ShopRecord shop = storage.getShopDirect(serverWorld.dimension(), pos);
			Optional<Optional<UUID>> unreadable = shop == null && storage.hasUnreadable()
					? storage.unreadableShopOwner(serverWorld.dimension(), pos) : Optional.empty();
			if (shop == null && unreadable.isEmpty()) return InteractionResult.PASS;
			boolean owner = shop != null ? shop.isOwner(serverPlayer.getUUID())
					: unreadable.get().filter(serverPlayer.getUUID()::equals).isPresent();
			if (owner || Permissions.LOCKSMITH_ADMIN.check(serverPlayer)) return InteractionResult.PASS;
			serverPlayer.sendSystemMessage(Component.literal("Shops are turned off on this server"));
			return InteractionResult.FAIL;
		});
		PlayerBlockBreakEvents.AFTER.register(ShopEvents::afterBlockBreak);
	}

	public static ShopPlacementResult createShopFromPlacedChest(ServerPlayer player, ServerLevel world, ItemStack stack, BlockPos pos) {
		if (!world.getBlockState(pos).is(Blocks.CHEST)) {
			return ShopPlacementResult.IGNORED;
		}

		if (!stack.has(DataComponents.CUSTOM_NAME)) {
			return ShopPlacementResult.IGNORED;
		}

		String chestName = stack.getHoverName().getString();
		return ShopItemNbt.readPreparedShop(stack, world.dimension(), pos)
				.map(record -> {
					if (!chestName.startsWith(ShopNameParser.formatShopName(record.priceAmount(), record.priceItem()))) {
						return ShopPlacementResult.INVALID_NAME;
					}

					return createShopIfAllowed(player, world, pos, record);
				})
				.or(() -> ShopNameParser.parsePriceName(chestName)
						.map(parsed -> new ShopRecord(player.getUUID(), world.dimension(), pos.immutable(), parsed.priceItem(), parsed.priceAmount()))
						.map(record -> createShopIfAllowed(player, world, pos, record)))
				.orElse(ShopPlacementResult.IGNORED);
	}

	private static ShopPlacementResult createShopIfAllowed(ServerPlayer player, ServerLevel world, BlockPos pos, ShopRecord record) {
		if (!Permissions.LOCKSMITH_SELL.check(player)) {
			return ShopPlacementResult.NO_PERMISSION;
		}
		if (!RegionChecks.isShopPlacementAllowed(world, pos)) {
			return ShopPlacementResult.OUTSIDE_REGION;
		}

		ShopStorage.get(world).putShop(record);
		return ShopPlacementResult.CREATED;
	}

	public enum ShopPlacementResult {
		IGNORED,
		CREATED,
		INVALID_NAME,
		OUTSIDE_REGION,
		NO_PERMISSION
	}

	private static InteractionResult onUseBlock(Player player, Level world, InteractionHand hand, BlockHitResult hitResult) {
		if (!(world instanceof ServerLevel serverWorld) || !(player instanceof ServerPlayer serverPlayer)) {
			return InteractionResult.PASS;
		}

		return handleShopUse(serverPlayer, serverWorld, hitResult.getBlockPos());
	}

	private static InteractionResult handleShopUse(ServerPlayer player, ServerLevel world, BlockPos pos) {
		ShopStorage storage = ShopStorage.findDirect(world.getServer());
		if (storage == null || storage.isEmpty()) return InteractionResult.PASS;
		if (storage.hasUnreadable()) {
			Optional<Optional<UUID>> unreadable = storage.unreadableShopOwner(world.dimension(), pos);
			if (unreadable.isPresent()) {
				if (unreadable.get().filter(player.getUUID()::equals).isPresent() || AdminShopAccess.isEnabled(player.getUUID())) {
					return InteractionResult.PASS;
				}
				player.sendSystemMessage(Component.literal("This shop cannot be used right now"));
				return InteractionResult.FAIL;
			}
		}
		ShopRecord record = storage.getShopDirect(world.dimension(), pos);
		if (record == null) return InteractionResult.PASS;
		if (hasOwnerAccess(record, player)) return InteractionResult.PASS;

		BlockEntity blockEntity = world.getBlockEntity(pos);
		if (!(blockEntity instanceof ChestBlockEntity)) {
			storage.removeShop(world.dimension(), pos);
			player.sendSystemMessage(Component.literal("This shop is no longer valid"));
			return InteractionResult.FAIL;
		}

		ShopScreens.openBuyScreen(player, record);
		return InteractionResult.SUCCESS;
	}

	private static boolean hasOwnerAccess(ShopRecord record, ServerPlayer player) {
		return record.isOwner(player.getUUID()) || AdminShopAccess.isEnabled(player.getUUID());
	}

	private static void afterBlockBreak(Level world, Player player, BlockPos pos, BlockState state, BlockEntity blockEntity) {
		if (world instanceof ServerLevel serverWorld) {
			ShopStorage storage = ShopStorage.findDirect(serverWorld.getServer());
			if (storage != null && !storage.isEmpty()) storage.removeShop(serverWorld.dimension(), pos);
		}
	}
}
