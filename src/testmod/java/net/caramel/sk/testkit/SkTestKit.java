package net.caramel.sk.testkit;

import com.mojang.authlib.GameProfile;
import net.minecraft.commands.arguments.StringArgument;
import net.caramel.sk.core.Permissions;
import net.caramel.sk.modules.locksmith.BuyScreenHandler;
import net.caramel.sk.modules.locksmith.ShopStorage;
import net.caramel.sk.modules.sentinel.SentinelModule;
import net.caramel.sk.modules.sentinel.config.IdSetting;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * Test-only mod for smoke servers. {@code /sktest <scenario>} drives an owner and a buyer through
 * Locksmith on the real server and prints one {@code SKTEST PASS|FAIL} line per check.
 */
public final class SkTestKit implements ModInitializer {
	private static final int SHOP_Y = 200;

	private static final Logger LOGGER = LoggerFactory.getLogger("sk-testkit");
	private static final List<Runnable> PENDING = new ArrayList<>();

	@Override
	public void onInitialize() {
		// Commands run inside another command are queued until it returns, so scenarios run on the next tick.
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			List<Runnable> due = new ArrayList<>(PENDING);
			PENDING.clear();
			due.forEach(Runnable::run);
			ItemManagerScenarios.tick();
			SoulbookScenarios.tick();
		});
		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> dispatcher.register(
				literal("sktest").then(argument("scenario", StringArgument.word()).executes(context -> {
					MinecraftServer server = context.getSource().getServer();
					String scenario = StringArgument.getString(context, "scenario");
					PENDING.add(() -> {
						Checks checks = new Checks(scenario);
						if (scenario.startsWith("sb-")) {
							SoulbookScenarios.start(scenario, server, checks, () -> report(checks));
							return;
						}
						try {
							run(scenario, server, checks);
						} catch (RuntimeException e) {
							checks.fail("exception", e.toString());
						}
						report(checks);
					});
					return 1;
				}))));
	}

	private static void report(Checks checks) {
		checks.lines.forEach(LOGGER::info);
		LOGGER.info("SKTEST DONE {} failures={}", checks.scenario, checks.failures);
	}

	private static void run(String scenario, MinecraftServer server, Checks checks) {
		ServerLevel level = server.overworld();
		BlockPos spawn = level.getRespawnData().pos();
		BlockPos commandShop = spawn.offset(2, 0, 0).atY(SHOP_Y);
		BlockPos anvilShop = spawn.offset(-2, 0, 0).atY(SHOP_Y);
		TestPlayer owner = TestPlayer.create(level, "Owner", spawn.offset(0, 0, 3).atY(SHOP_Y));
		TestPlayer buyer = TestPlayer.create(level, "Buyer", spawn.offset(0, 0, -3).atY(SHOP_Y));
		switch (scenario) {
			case "create" -> create(server, level, owner, commandShop, anvilShop, checks);
			case "purchase" -> purchase(level, owner, buyer, commandShop, checks);
			case "persisted" -> persisted(level, owner, buyer, commandShop, checks);
			case "disabled" -> disabled(level, owner, buyer, commandShop, checks);
			case "protected" -> protectedShop(level, owner, buyer, commandShop, checks);
			case "regions" -> regions(server, level, owner, spawn, checks);
			case "remove" -> remove(level, owner, commandShop, anvilShop, checks);
			case "ores" -> countOres(level, checks);
			case "touch" -> {
				// Ordinary chest use and breaking, to show a switched-off Locksmith writes no world data for it.
				BlockPos pos = spawn.offset(-4, 0, 4).atY(SHOP_Y);
				level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
				owner.use(level, pos);
				owner.closeContainer();
				owner.gameMode.destroyBlock(pos);
				checks.check("plain chest used and broken", level.getBlockState(pos).isAir(), "state " + level.getBlockState(pos));
			}
			case "unreadable" -> {
				// The upgrade fixture's record that names removedmod:coin, at 12 70 10 in the overworld.
				BlockPos pos = new BlockPos(12, 70, 10);
				level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
				AbstractContainerMenu menu = buyer.use(level, pos);
				checks.check("unreadable shop stays closed to others", menu == null && buyer.lastResult == InteractionResult.FAIL,
						"buyer got " + menu + " / " + buyer.lastResult);
				AbstractContainerMenu ownerMenu = owner.use(level, pos);
				checks.check("owner opens unreadable shop", ownerMenu instanceof ChestMenu && !(ownerMenu instanceof BuyScreenHandler),
						"owner got " + ownerMenu);
				owner.closeContainer();
			}
			case "sentinel-ids" -> sentinelIds(checks);
			case "perms" -> {
				// A fake player never logs in, so permission mods have nothing attached to it. The offline-player
				// context is how Fabric asks them about a player who is not online.
				var context = net.fabricmc.fabric.api.permission.v1.PermissionContext.offlinePlayer(owner.getUUID(), server).join();
				for (Permissions permission : Permissions.values()) {
					checks.lines.add("SKTEST PERM Owner " + permission.nodeName() + "=" + permission.check(context));
				}
			}
			case "legacyitem" -> {
				// The tag layout written by standalone Locksmith 1.0.1, built by hand rather than through ShopItemNbt.
				CompoundTag shop = new CompoundTag();
				shop.store("Owner", UUIDUtil.CODEC, owner.getUUID());
				shop.putString("PriceItem", "minecraft:emerald");
				shop.putInt("PriceAmount", 7);
				CompoundTag root = new CompoundTag();
				root.put("locksmith", shop);
				ItemStack legacy = namedChest("7 emerald");
				legacy.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
				BlockPos pos = spawn.offset(6, 0, -6).atY(SHOP_Y);
				place(level, TestPlayer.create(level, "Placer", pos.offset(3, 0, 0)), legacy, pos);
				var record = ShopStorage.get(level).getShop(level.dimension(), pos);
				checks.check("legacy prepared chest keeps owner and price", record.isPresent() && record.get().isOwner(owner.getUUID())
						&& record.get().priceItem() == Items.EMERALD && record.get().priceAmount() == 7, "record " + record);
			}
			default -> {
				if (!ItemManagerScenarios.run(scenario, server, level, spawn, checks)
						&& !TownScenarios.run(scenario, server, level, spawn, checks)) checks.fail("scenario", "unknown scenario " + scenario);
			}
		}
	}

	/** Counts diamond ore in freshly generated chunks far from spawn. Same seed and area every run. */
	private static void countOres(ServerLevel level, Checks checks) {
		int diamonds = 0;
		long layout = 1;
		int chunks = 0;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int cx = 200; cx < 208; cx++) {
			for (int cz = 200; cz < 208; cz++) {
				var chunk = level.getChunk(cx, cz);
				chunks++;
				for (int x = 0; x < 16; x++) {
					for (int z = 0; z < 16; z++) {
						for (int y = level.getMinY(); y < 16; y++) {
							pos.set(chunk.getPos().getMinBlockX() + x, y, chunk.getPos().getMinBlockZ() + z);
							var state = chunk.getBlockState(pos);
							if (state.is(Blocks.DIAMOND_ORE) || state.is(Blocks.DEEPSLATE_DIAMOND_ORE)) {
								diamonds++;
								layout = 31 * layout + pos.asLong();
								layout = 31 * layout + (state.is(Blocks.DIAMOND_ORE) ? 1 : 2);
							}
						}
					}
				}
			}
		}
		checks.lines.add("SKTEST ORES chunks=" + chunks + " diamond=" + diamonds + " layout=" + Long.toHexString(layout));
	}

	private static void create(MinecraftServer server, ServerLevel level, TestPlayer owner, BlockPos commandShop,
			BlockPos anvilShop, Checks checks) {
		ItemStack prepared = prepareWithCommand(server, owner, checks);
		checks.check("sell command tags chest", prepared.has(DataComponents.CUSTOM_DATA), "no locksmith tag on " + prepared);
		place(level, owner, prepared, commandShop);
		checks.check("command chest becomes shop", ownerOf(level, commandShop, owner), "no shop owned by Owner at " + commandShop);

		ItemStack renamed = renameInAnvil(level, owner, "3 diamond");
		checks.check("anvil renames chest", renamed.is(Items.CHEST) && "3 diamond".equals(renamed.getHoverName().getString()),
				"anvil result " + renamed);
		place(level, owner, renamed, anvilShop);
		checks.check("anvil chest becomes shop", ownerOf(level, anvilShop, owner), "no shop owned by Owner at " + anvilShop);

		ChestBlockEntity chest = (ChestBlockEntity) level.getBlockEntity(commandShop);
		chest.setItem(0, new ItemStack(Items.OAK_LOG, 5));
		chest.setItem(1, new ItemStack(Items.OAK_LOG, 64));
		for (int slot = 2; slot < chest.getContainerSize(); slot++) chest.setItem(slot, new ItemStack(Items.STONE, 64));
		chest.setChanged();
	}

	private static void purchase(ServerLevel level, TestPlayer owner, TestPlayer buyer, BlockPos shop, Checks checks) {
		ChestBlockEntity chest = (ChestBlockEntity) level.getBlockEntity(shop);
		AbstractContainerMenu ownerMenu = owner.use(level, shop);
		checks.check("owner opens real chest", ownerMenu instanceof ChestMenu && !(ownerMenu instanceof BuyScreenHandler),
				"owner got " + ownerMenu);

		AbstractContainerMenu menu = buyer.use(level, shop);
		checks.check("buyer gets buy screen", menu instanceof BuyScreenHandler, "buyer got " + menu);
		if (!(menu instanceof BuyScreenHandler)) return;
		checks.check("buy screen shows stock", menu.getSlot(0).getItem().is(Items.OAK_LOG) && menu.getSlot(0).getItem().getCount() == 5,
				"slot 0 shows " + menu.getSlot(0).getItem());

		buyer.getInventory().clearContent();
		menu.clicked(0, 0, ContainerInput.PICKUP, buyer);
		checks.check("no payment moves nothing", chest.getItem(0).is(Items.OAK_LOG) && chest.getItem(0).getCount() == 5
				&& buyer.getInventory().countItem(Items.OAK_LOG) == 0, "chest " + chest.getItem(0) + ", buyer logs " + buyer.getInventory().countItem(Items.OAK_LOG));
		checks.check("display item not taken", menu.getCarried().isEmpty(), "carried " + menu.getCarried());

		buyer.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 1));
		menu.clicked(0, 0, ContainerInput.PICKUP, buyer);
		checks.check("short payment moves nothing", chest.getItem(0).getCount() == 5 && buyer.getInventory().countItem(Items.DIAMOND) == 1,
				"chest " + chest.getItem(0) + ", buyer diamonds " + buyer.getInventory().countItem(Items.DIAMOND));

		for (int slot = 0; slot < buyer.getInventory().getContainerSize(); slot++) buyer.getInventory().setItem(slot, new ItemStack(Items.DIRT, 64));
		buyer.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 2));
		menu.clicked(0, 0, ContainerInput.PICKUP, buyer);
		checks.check("full buyer inventory moves nothing", chest.getItem(0).getCount() == 5 && buyer.getInventory().countItem(Items.DIAMOND) == 2,
				"chest " + chest.getItem(0) + ", buyer diamonds " + buyer.getInventory().countItem(Items.DIAMOND));

		buyer.getInventory().clearContent();
		buyer.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 2));
		menu.clicked(0, 0, ContainerInput.PICKUP, buyer);
		checks.check("purchase pays owner", chest.getItem(0).is(Items.DIAMOND) && chest.getItem(0).getCount() == 2,
				"chest slot 0 " + chest.getItem(0));
		checks.check("purchase gives stock", buyer.getInventory().countItem(Items.OAK_LOG) == 5 && buyer.getInventory().countItem(Items.DIAMOND) == 0,
				"buyer logs " + buyer.getInventory().countItem(Items.OAK_LOG) + ", diamonds " + buyer.getInventory().countItem(Items.DIAMOND));
		checks.check("quick move does nothing", menu.quickMoveStack(buyer, 1).isEmpty() && chest.getItem(1).getCount() == 64,
				"chest slot 1 " + chest.getItem(1));
		buyer.closeContainer();
	}

	private static void persisted(ServerLevel level, TestPlayer owner, TestPlayer buyer, BlockPos shop, Checks checks) {
		checks.check("shop survives restart", ownerOf(level, shop, owner), "no shop owned by Owner at " + shop);
		if (level.getBlockEntity(shop) instanceof ChestBlockEntity chest) {
			checks.check("payment survives restart", chest.getItem(0).is(Items.DIAMOND) && chest.getItem(0).getCount() == 2,
					"chest slot 0 " + chest.getItem(0));
			checks.check("stock survives restart", chest.getItem(1).is(Items.OAK_LOG) && chest.getItem(1).getCount() == 64,
					"chest slot 1 " + chest.getItem(1));
		} else {
			checks.fail("chest survives restart", "no chest at " + shop);
		}
		checks.check("buyer still gets buy screen", buyer.use(level, shop) instanceof BuyScreenHandler, "buyer got " + buyer.menu);
		buyer.closeContainer();
	}

	private static void disabled(ServerLevel level, TestPlayer owner, TestPlayer buyer, BlockPos shop, Checks checks) {
		protectedShop(level, owner, buyer, shop, checks);
		ItemStack renamed = new ItemStack(Items.CHEST);
		renamed.set(DataComponents.CUSTOM_NAME, Component.literal("3 diamond"));
		BlockPos newShop = shop.offset(0, 0, 6);
		place(level, owner, renamed, newShop);
		checks.check("no new shops while disabled", level.getBlockState(newShop).is(Blocks.CHEST) && !hasShop(level, newShop),
				"state " + level.getBlockState(newShop) + ", shop " + hasShop(level, newShop));
	}

	private static void protectedShop(ServerLevel level, TestPlayer owner, TestPlayer buyer, BlockPos shop, Checks checks) {
		checks.check("shop record kept while disabled", ownerOf(level, shop, owner), "no shop at " + shop);
		AbstractContainerMenu menu = buyer.use(level, shop);
		checks.check("buyer blocked while disabled", menu == null && buyer.lastResult == InteractionResult.FAIL,
				"buyer got " + menu + " / " + buyer.lastResult);
		AbstractContainerMenu ownerMenu = owner.use(level, shop);
		checks.check("owner opens chest while disabled", ownerMenu instanceof ChestMenu && !(ownerMenu instanceof BuyScreenHandler),
				"owner got " + ownerMenu);
		owner.closeContainer();
	}

	private static void regions(MinecraftServer server, ServerLevel level, TestPlayer owner, BlockPos spawn, Checks checks) {
		CommandSourceStack admin = owner.createCommandSourceStack().withPermission(LevelBasedPermissionSet.GAMEMASTER).withSuppressedOutput();
		BlockPos far = spawn.offset(500, 0, 500).atY(SHOP_Y);
		ItemStack outside = namedChest("2 diamond");
		place(level, owner, outside, far);
		checks.check("enforced region blocks far shop", !hasShop(level, far), "shop created outside regions");

		owner.teleportTo(far.getX() - 3, SHOP_Y, far.getZ() - 3);
		server.getCommands().performPrefixedCommand(admin, "ls region pos1");
		owner.teleportTo(far.getX() + 8, SHOP_Y + 4, far.getZ() + 8);
		server.getCommands().performPrefixedCommand(admin, "ls region pos2");
		server.getCommands().performPrefixedCommand(admin, "locksmith region confirm market");
		checks.check("region saved", net.caramel.sk.modules.locksmith.RegionStorage.get(server).hasRegion("market"), "region market missing");

		BlockPos inside = far.offset(0, 0, 2);
		owner.teleportTo(inside.getX() + 3, SHOP_Y, inside.getZ() + 3);
		place(level, owner, namedChest("2 diamond"), inside);
		checks.check("shop allowed inside region", ownerOf(level, inside, owner), "no shop inside region");

		server.getCommands().performPrefixedCommand(admin, "ls region delete market");
		checks.check("region deleted", !net.caramel.sk.modules.locksmith.RegionStorage.get(server).hasRegion("market"), "region market kept");
		server.getCommands().performPrefixedCommand(admin, "ls admin");
		AbstractContainerMenu adminMenu = TestPlayer.create(level, "Buyer", inside.offset(2, 0, 0)).use(level, inside);
		checks.check("buyer still uses shop after region delete", adminMenu instanceof BuyScreenHandler, "got " + adminMenu);
		AbstractContainerMenu ownerAdmin = owner.use(level, inside);
		checks.check("admin access opens chest", ownerAdmin instanceof ChestMenu && !(ownerAdmin instanceof BuyScreenHandler), "got " + ownerAdmin);
		server.getCommands().performPrefixedCommand(admin, "ls admin");
	}

	private static void remove(ServerLevel level, TestPlayer owner, BlockPos commandShop, BlockPos anvilShop, Checks checks) {
		for (BlockPos pos : List.of(commandShop, anvilShop)) {
			owner.gameMode.destroyBlock(pos);
			checks.check("breaking chest removes shop " + pos.toShortString(), !hasShop(level, pos) && level.getBlockState(pos).isAir(),
					"state " + level.getBlockState(pos) + ", shop " + hasShop(level, pos));
		}
	}

	private static ItemStack prepareWithCommand(MinecraftServer server, TestPlayer owner, Checks checks) {
		owner.getInventory().clearContent();
		owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.CHEST, 2));
		server.getCommands().performPrefixedCommand(owner.createCommandSourceStack(), "ls sell 2 minecraft:diamond");
		for (int slot = 0; slot < owner.getInventory().getContainerSize(); slot++) {
			ItemStack stack = owner.getInventory().getItem(slot);
			if (stack.is(Items.CHEST) && stack.has(DataComponents.CUSTOM_NAME)) return stack.copy();
		}
		checks.fail("sell command", "no prepared chest in inventory, messages " + owner.messages);
		return namedChest("2 diamond");
	}

	private static ItemStack renameInAnvil(ServerLevel level, TestPlayer owner, String name) {
		owner.experienceLevel = 30;
		AnvilMenu anvil = new AnvilMenu(1, owner.getInventory(), ContainerLevelAccess.NULL);
		anvil.getSlot(0).set(new ItemStack(Items.CHEST));
		anvil.setItemName(name);
		ItemStack result = anvil.getSlot(2).getItem().copy();
		anvil.getSlot(0).set(ItemStack.EMPTY);
		return result;
	}

	static ItemStack namedChest(String name) {
		ItemStack stack = new ItemStack(Items.CHEST);
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
		return stack;
	}

	/** Places the stack the way a player does: right-clicking the top of a block below the target. */
	static void place(ServerLevel level, TestPlayer player, ItemStack stack, BlockPos target) {
		level.getChunk(target);
		level.setBlock(target, Blocks.AIR.defaultBlockState(), 3);
		level.setBlock(target.below(), Blocks.STONE.defaultBlockState(), 3);
		player.setItemInHand(InteractionHand.MAIN_HAND, stack);
		BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(target.below()).add(0, 0.5, 0), Direction.UP, target.below(), false);
		player.gameMode.useItemOn(player, level, stack, InteractionHand.MAIN_HAND, hit);
	}

	private static boolean hasShop(ServerLevel level, BlockPos pos) {
		return ShopStorage.get(level).getShop(level.dimension(), pos).isPresent();
	}

	private static boolean ownerOf(ServerLevel level, BlockPos pos, TestPlayer owner) {
		return ShopStorage.get(level).getShop(level.dimension(), pos).map(record -> record.isOwner(owner.getUUID())).orElse(false);
	}

	/** A fake player that keeps the menu it was asked to open, so tests can click in it. */
	static final class TestPlayer extends FakePlayer {
		AbstractContainerMenu menu;
		InteractionResult lastResult;
		final List<String> messages = new java.util.ArrayList<>();

		@Override
		public void sendSystemMessage(net.minecraft.network.chat.Component message) {
			messages.add(message.getString());
		}

		@Override
		public void sendSystemMessage(net.minecraft.network.chat.Component message, boolean overlay) {
			messages.add(message.getString());
		}

		private TestPlayer(ServerLevel level, GameProfile profile) {
			super(level, profile);
		}

		static TestPlayer create(ServerLevel level, String name, BlockPos at) {
			TestPlayer player = new TestPlayer(level, new GameProfile(UUIDUtil.createOfflinePlayerUUID(name), name));
			player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
			return player;
		}

		@Override
		public OptionalInt openMenu(MenuProvider provider) {
			if (provider == null) return OptionalInt.empty();
			menu = provider.createMenu(1, getInventory(), this);
			if (menu != null) containerMenu = menu;
			return menu == null ? OptionalInt.empty() : OptionalInt.of(1);
		}

		@Override
		public void closeContainer() {
			menu = null;
			containerMenu = inventoryMenu;
		}

		/** Finishes using the item in {@code hand} at once, as when a drink or meal completes. */
		void finishUsing(InteractionHand hand) {
			startUsingItem(hand);
			completeUsingItem();
		}

		AbstractContainerMenu use(ServerLevel level, BlockPos pos) {
			menu = null;
			// Interact empty-handed, then put the held stack back so scenarios keep their fixtures.
			ItemStack held = getMainHandItem();
			setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
			lastResult = gameMode.useItemOn(this, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
			if (getMainHandItem().isEmpty()) setItemInHand(InteractionHand.MAIN_HAND, held);
			return menu;
		}
	}

	/**
	 * Saves Discord IDs through Sentinel's own save path, as its Discord /sentinel command does, from another
	 * thread like Discord's. Then checks the running settings and a rejected ID.
	 */
	private static void sentinelIds(Checks checks) {
		Thread discord = Thread.ofPlatform().name("fake-discord").start(() -> {
			try {
				SentinelModule.setId(IdSetting.WHITELIST_CHANNEL, "923456789012345678");
				SentinelModule.setId(IdSetting.BANNED_ROLE, "");
				checks.check("channel ID applied", SentinelModule.config().whitelist.channelId.equals("923456789012345678"),
						SentinelModule.config().whitelist.channelId);
				checks.check("empty role ID applied", SentinelModule.config().bans.bannedRoleId.isEmpty(), SentinelModule.config().bans.bannedRoleId);
			} catch (Exception e) {
				checks.fail("saving IDs", e.toString());
			}
			try {
				SentinelModule.setId(IdSetting.BAN_LOG_CHANNEL, "12\"34");
				checks.fail("rejects a malformed ID", "saved");
			} catch (Exception e) {
				checks.check("rejects a malformed ID", SentinelModule.config().bans.logChannelId.equals("323456789012345678"), e.toString());
			}
		});
		try {
			discord.join(10_000);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		checks.check("finished", !discord.isAlive(), "still running");
	}

	static final class Checks {
		final String scenario;
		final List<String> lines = new ArrayList<>();
		int failures;

		Checks(String scenario) {
			this.scenario = scenario;
		}

		void check(String name, boolean ok, String detail) {
			if (ok) lines.add("SKTEST PASS " + scenario + ": " + name);
			else fail(name, detail);
		}

		void fail(String name, String detail) {
			failures++;
			lines.add("SKTEST FAIL " + scenario + ": " + name + ": " + detail);
		}
	}
}
