package net.caramel.sk.testkit;

import net.caramel.sk.modules.itemmanager.DeathProtection;
import net.caramel.sk.modules.itemmanager.ItemManagerModule;
import net.caramel.sk.modules.itemmanager.ItemManagerSettings;
import net.caramel.sk.modules.locksmith.BuyScreenHandler;
import net.caramel.sk.modules.locksmith.ShopRecord;
import net.caramel.sk.modules.locksmith.ShopStorage;
import net.caramel.sk.testkit.SkTestKit.Checks;
import net.caramel.sk.testkit.SkTestKit.TestPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.sensing.NearestItemSensor;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.monster.piglin.PiglinAi;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BrushableBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.entity.TrialSpawnerBlockEntity;
import net.minecraft.world.level.block.entity.vault.VaultBlockEntity;
import net.minecraft.world.level.block.entity.vault.VaultConfig;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.phys.AABB;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Item Manager checks on a real server. The smoke script sets the rules with {@code /im} first; each
 * scenario reads the active rules and asserts exact totals from deterministic fixtures.
 */
final class ItemManagerScenarios {
	private static final int Y = 200;

	private ItemManagerScenarios() {
	}

	static boolean run(String scenario, MinecraftServer server, ServerLevel level, BlockPos spawn, Checks checks) {
		BlockPos base = spawn.offset(40, 0, 40).atY(Y);
		switch (scenario) {
			case "im-prepare" -> prepare(level, base, checks);
			case "im-perms" -> perms(server, level, base, checks);
			case "im-loot" -> loot(server, level, base, checks);
			case "im-sources" -> sources(level, base, checks);
			case "im-chances" -> chances(level, base, checks);
			case "im-limits" -> limits(level, base, checks);
			case "im-shop" -> shop(level, base.offset(20, 0, 0), checks);
			case "im-storage" -> storage(level, base, checks);
			case "im-collect" -> collect(level, base, checks);
			case "im-guard" -> guard(level, base, checks);
			case "im-enchant" -> enchant(server, level, base, checks);
			case "im-protect" -> protect(level, base, checks);
			case "im-perf" -> perf(level, base, checks);
			case "im-load" -> startLoad(server, level, base, checks);
			default -> {
				return false;
			}
		}
		return true;
	}

	/**
	 * Force-loads the scenario area. Item entities added to a chunk that is loaded but not entity-ticking are
	 * hidden from entity queries, so the harness repeats this until every chunk reports ready.
	 */
	private static void prepare(ServerLevel level, BlockPos base, Checks checks) {
		boolean ready = true;
		for (int x = (base.getX() - 32) >> 4; x <= (base.getX() + 48) >> 4; x++) {
			for (int z = (base.getZ() - 32) >> 4; z <= (base.getZ() + 32) >> 4; z++) {
				level.setChunkForced(x, z, true);
				ready &= level.areEntitiesActuallyLoadedAndTicking(new net.minecraft.world.level.ChunkPos(x, z));
			}
		}
		checks.check("the scenario area is entity-ticking", ready, "still loading");
	}

	// --- Helpers --------------------------------------------------------------------------------

	private static double rate(String id) {
		ItemManagerSettings settings = ItemManagerModule.settings();
		return settings == null ? 1.0 : settings.rule(Identifier.parse(id)).rate();
	}

	private static int held(TestPlayer player, Item item) {
		int count = player.getInventory().countItem(item);
		ItemStack carried = player.containerMenu.getCarried();
		return carried.is(item) ? count + carried.getCount() : count;
	}

	/** Sums and removes the item entities of {@code item} near {@code pos}. */
	private static int collectDrops(ServerLevel level, BlockPos pos, Item item, double radius) {
		int total = 0;
		for (ItemEntity entity : level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(radius))) {
			if (entity.getItem().is(item)) {
				total += entity.getItem().getCount();
				entity.discard();
			}
		}
		return total;
	}

	private static String describeDrops(ServerLevel level, BlockPos pos) {
		return level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(40)).stream()
				.map(e -> e.getItem() + "@" + e.blockPosition().subtract(pos).toShortString() + (e.isRemoved() ? " removed" : "")).toList().toString();
	}

	private static void clearDrops(ServerLevel level, BlockPos pos) {
		level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(12)).forEach(ItemEntity::discard);
	}

	private static Holder<Enchantment> enchantment(ServerLevel level, ResourceKey<Enchantment> key) {
		return level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
	}

	private static ItemStack enchanted(ServerLevel level, Item item, ResourceKey<Enchantment> key, int lvl) {
		ItemStack stack = new ItemStack(item);
		stack.enchant(enchantment(level, key), lvl);
		return stack;
	}

	private static TestPlayer player(ServerLevel level, String name, BlockPos at) {
		level.getChunk(at);
		TestPlayer player = TestPlayer.create(level, name, at);
		player.getInventory().clearContent();
		return player;
	}

	private static ItemStack shulkerWith(ItemStack... contents) {
		ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
		shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
		return shulker;
	}

	private static ChestBlockEntity chest(ServerLevel level, BlockPos pos) {
		level.getChunk(pos);
		level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
		level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
		return (ChestBlockEntity) level.getBlockEntity(pos);
	}


	// --- IM-1 -----------------------------------------------------------------------------------

	private static void perms(MinecraftServer server, ServerLevel level, BlockPos base, Checks checks) {
		TestPlayer player = player(level, "Pat", base);
		double before = rate("minecraft:diamond");
		server.getCommands().performPrefixedCommand(player.createCommandSourceStack(), "im rates diamond 7");
		checks.check("player without sphinx-kit.itemmanager.edit cannot edit", rate("minecraft:diamond") == before,
				"rate changed from " + before + " to " + rate("minecraft:diamond"));
		checks.check("editing gives no bypass and the player has no limits bypass", !player.isCreative(), "creative");
	}

	// --- IM-2 -----------------------------------------------------------------------------------

	private static void loot(MinecraftServer server, ServerLevel level, BlockPos base, Checks checks) {
		double diamondRate = rate("minecraft:diamond");
		double chickenRate = rate("minecraft:chicken");
		boolean exact = diamondRate == Math.floor(diamondRate);
		TestPlayer miner = player(level, "Miner", base.offset(0, 0, -2));
		BlockPos ore = base.offset(0, 0, 0);
		clearDrops(level, ore);

		int breaks = exact ? 20 : 400;
		int diamonds = 0;
		boolean eachInRange = true;
		for (int i = 0; i < breaks; i++) {
			level.setBlockAndUpdate(ore, Blocks.DIAMOND_ORE.defaultBlockState());
			miner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
			miner.gameMode.destroyBlock(ore);
			int dropped = collectDrops(level, ore, Items.DIAMOND, 3);
			diamonds += dropped;
			eachInRange &= dropped == Math.floor(diamondRate) || dropped == Math.ceil(diamondRate);
		}
		if (exact) {
			checks.check("block drops scale exactly at rate " + diamondRate, diamonds == breaks * (int) diamondRate,
					diamonds + " diamonds from " + breaks + " ores");
		} else {
			double expectedTotal = breaks * diamondRate;
			checks.check("block drops average rate " + diamondRate, eachInRange && Math.abs(diamonds - expectedTotal) <= expectedTotal * 0.25 + 10,
					diamonds + " diamonds from " + breaks + " ores, each in range " + eachInRange);
		}

		boolean fortuneOk = true;
		List<Integer> fortune = new ArrayList<>();
		for (int i = 0; i < 20; i++) {
			level.setBlockAndUpdate(ore, Blocks.DIAMOND_ORE.defaultBlockState());
			miner.setItemInHand(InteractionHand.MAIN_HAND, enchanted(level, Items.IRON_PICKAXE, Enchantments.FORTUNE, 3));
			miner.gameMode.destroyBlock(ore);
			int dropped = collectDrops(level, ore, Items.DIAMOND, 3);
			fortune.add(dropped);
			if (diamondRate == 2.0) fortuneOk &= dropped % 2 == 0 && dropped >= 2 && dropped <= 8;
			if (diamondRate == 0.0) fortuneOk &= dropped == 0;
			if (diamondRate == 1.0) fortuneOk &= dropped >= 1 && dropped <= 4;
		}
		checks.check("Fortune applies before the rate", fortuneOk, "drops " + fortune);

		level.setBlockAndUpdate(ore, Blocks.DIAMOND_ORE.defaultBlockState());
		miner.setItemInHand(InteractionHand.MAIN_HAND, enchanted(level, Items.IRON_PICKAXE, Enchantments.SILK_TOUCH, 1));
		boolean silkBroke = miner.gameMode.destroyBlock(ore);
		String silkSeen = describeDrops(level, ore);
		int silkOre = collectDrops(level, ore, Items.DIAMOND_ORE, 3);
		int silkDiamonds = collectDrops(level, ore, Items.DIAMOND, 3);
		checks.check("Silk Touch diamond ore ignores the diamond rule", silkOre == 1 && silkDiamonds == 0,
				silkOre + " ore, " + silkDiamonds + " diamonds (broke " + silkBroke + ", tool " + miner.getMainHandItem() + ", drops " + silkSeen + ")");

		level.setBlockAndUpdate(ore, Blocks.DIAMOND_ORE.defaultBlockState());
		String at = ore.getX() + " " + ore.getY() + " " + ore.getZ();
		server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withLevel(level),
				"loot spawn " + at + " mine " + at + " minecraft:iron_pickaxe");
		String lootSeen = describeDrops(level, ore);
		int command = collectDrops(level, ore, Items.DIAMOND, 3);
		checks.check("/loot is an administrative grant and is not scaled", command == 1, command + " diamonds (drops " + lootSeen + ")");
		level.setBlockAndUpdate(ore, Blocks.AIR.defaultBlockState());

		BlockPos pen = base.offset(6, 0, 0);
		int chicken = 0;
		for (int i = 0; i < 20; i++) {
			Chicken bird = EntityTypes.CHICKEN.create(level, EntitySpawnReason.COMMAND);
			bird.setPos(pen.getX() + 0.5, pen.getY(), pen.getZ() + 0.5);
			level.addFreshEntity(bird);
			miner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			bird.hurtServer(level, level.damageSources().playerAttack(miner), 100f);
			chicken += collectDrops(level, pen, Items.CHICKEN, 3);
			clearDrops(level, pen);
		}
		if (chickenRate == Math.floor(chickenRate)) {
			checks.check("mob loot scales exactly at rate " + chickenRate, chicken == 20 * (int) chickenRate, chicken + " raw chicken from 20 chickens");
		}
		boolean lootingOk = true;
		List<Integer> looting = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			Chicken bird = EntityTypes.CHICKEN.create(level, EntitySpawnReason.COMMAND);
			bird.setPos(pen.getX() + 0.5, pen.getY(), pen.getZ() + 0.5);
			level.addFreshEntity(bird);
			miner.setItemInHand(InteractionHand.MAIN_HAND, enchanted(level, Items.DIAMOND_SWORD, Enchantments.LOOTING, 3));
			bird.hurtServer(level, level.damageSources().playerAttack(miner), 100f);
			int dropped = collectDrops(level, pen, Items.CHICKEN, 3);
			looting.add(dropped);
			clearDrops(level, pen);
			if (chickenRate == 2.0) lootingOk &= dropped % 2 == 0 && dropped >= 2;
			if (chickenRate == 0.0) lootingOk &= dropped == 0;
		}
		checks.check("Looting applies before the rate", lootingOk, "drops " + looting);

		BlockPos pond = base.offset(-6, 0, 0);
		TestPlayer angler = player(level, "Angler", pond);
		int caught = 0;
		for (int i = 0; i < 5; i++) {
			ItemStack rod = new ItemStack(Items.FISHING_ROD);
			angler.setItemInHand(InteractionHand.MAIN_HAND, rod);
			FishingHook hook = new FishingHook(angler, level, 0, 0);
			level.addFreshEntity(hook);
			setField(hook, "nibble", 20);
			hook.retrieve(rod);
			caught += collectDrops(level, pond, Items.DIAMOND, 8);
		}
		checks.check("fishing rewards scale exactly", caught == (int) (20 * diamondRate), caught + " diamonds from 5 catches of 4");

		BlockPos chestPos = base.offset(0, 0, 6);
		ChestBlockEntity nested = chest(level, chestPos);
		nested.setLootTable(lootKey("sktest:nested_chest"), 42L);
		TestPlayer looter = player(level, "Looter", chestPos.offset(0, 0, 2));
		looter.use(level, chestPos);
		looter.closeContainer();
		int first = nested.countItem(Items.DIAMOND);
		int dirt = nested.countItem(Items.DIRT);
		checks.check("nested container loot scales once", first == (int) (4 * diamondRate) && dirt == 3, first + " diamonds, " + dirt + " dirt");
		looter.use(level, chestPos);
		looter.closeContainer();
		checks.check("reopening a container never rerolls", nested.countItem(Items.DIAMOND) == first && nested.countItem(Items.DIRT) == 3,
				nested.countItem(Items.DIAMOND) + " diamonds");

		BlockPos fullPos = base.offset(3, 0, 6);
		ChestBlockEntity full = chest(level, fullPos);
		full.setLootTable(lootKey("sktest:full_chest"), 42L);
		looter.use(level, fullPos);
		looter.closeContainer();
		int fullDiamonds = full.countItem(Items.DIAMOND);
		int stone = full.countItem(Items.STONE);
		int expectedFull = (int) Math.min(64, Math.floor(64 * diamondRate));
		checks.check("a full generated chest keeps ordinary loot and drops bonus that does not fit",
				fullDiamonds == expectedFull && stone == 26 * 64, fullDiamonds + " diamonds, " + stone + " stone");

		TestPlayer victim = player(level, "Victim", base.offset(0, 0, 12));
		victim.getInventory().add(new ItemStack(Items.DIAMOND, 5));
		// Fabric fake players are invulnerable, so the death runs directly.
		victim.die(level.damageSources().genericKill());
		String deathSeen = describeDrops(level, victim.blockPosition()) + " held " + victim.getInventory().countItem(Items.DIAMOND);
		int deathDrops = collectDrops(level, victim.blockPosition(), Items.DIAMOND, 4);
		checks.check("a player's death drops exactly what they carried", deathDrops == 5, deathDrops + " diamonds dropped " + deathSeen);

		BlockPos boxPos = base.offset(-3, 0, 6);
		level.setBlockAndUpdate(boxPos, Blocks.SHULKER_BOX.defaultBlockState());
		((ShulkerBoxBlockEntity) level.getBlockEntity(boxPos)).setItem(0, new ItemStack(Items.DIAMOND, 5));
		miner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
		miner.gameMode.destroyBlock(boxPos);
		List<ItemEntity> boxes = level.getEntitiesOfClass(ItemEntity.class, new AABB(boxPos).inflate(3), entity -> entity.getItem().is(Items.SHULKER_BOX));
		int boxCount = boxes.stream().mapToInt(entity -> entity.getItem().getCount()).sum();
		int inside = boxes.stream().mapToInt(entity -> entity.getItem().getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY)
				.nonEmptyItemCopyStream().filter(stack -> stack.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum()).sum();
		checks.check("a broken filled shulker box keeps its contents unscaled", boxCount == 1 && inside == 5, boxCount + " boxes holding " + inside);
		boxes.forEach(ItemEntity::discard);
	}

	/** Expects {@code /im protect} to be on for armor and tools only. */
	private static void protect(ServerLevel level, BlockPos base, Checks checks) {
		TestPlayer victim = player(level, "Protected", base.offset(0, 0, 12));
		clearDrops(level, victim.blockPosition());
		var inventory = victim.getInventory();
		victim.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
		victim.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
		victim.setItemSlot(EquipmentSlot.FEET, enchanted(level, Items.IRON_BOOTS, Enchantments.VANISHING_CURSE, 1));
		inventory.setItem(3, new ItemStack(Items.DIAMOND_PICKAXE));
		inventory.setItem(4, new ItemStack(Items.DIAMOND_SWORD));
		inventory.setItem(20, new ItemStack(Items.DIAMOND, 5));
		victim.containerMenu.setCarried(new ItemStack(Items.DIAMOND_HELMET));
		victim.inventoryMenu.getSlot(1).set(new ItemStack(Items.IRON_SHOVEL));
		victim.die(level.damageSources().genericKill());

		TestPlayer finder = player(level, "Finder", base.offset(0, 0, 12));
		level.getEntitiesOfClass(ItemEntity.class, new AABB(victim.blockPosition()).inflate(4), drop -> drop.getItem().is(Items.DIAMOND_SWORD)).forEach(drop -> {
			drop.setNoPickUpDelay();
			drop.playerTouch(finder);
		});
		checks.check("anyone can take unprotected drops", held(finder, Items.DIAMOND_SWORD) == 1, "not taken");
		int diamonds = collectDrops(level, victim.blockPosition(), Items.DIAMOND, 4);
		checks.check("unprotected items drop on death", diamonds == 5, diamonds + " diamonds");
		List<Item> reserved = List.of(Items.ELYTRA, Items.SHIELD, Items.DIAMOND_PICKAXE, Items.DIAMOND_HELMET, Items.IRON_SHOVEL);
		List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(victim.blockPosition()).inflate(4));
		checks.check("protected items drop on death, also from the cursor and crafting slots", drops.size() == reserved.size() && victim.getInventory().isEmpty()
				&& reserved.stream().allMatch(item -> drops.stream().anyMatch(drop -> drop.getItem().is(item))),
				describeDrops(level, victim.blockPosition()));

		TestPlayer thief = player(level, "Thief", base.offset(0, 0, 12));
		ChestBlockEntity chest = new ChestBlockEntity(base, Blocks.CHEST.defaultBlockState());
		for (ItemEntity drop : drops) {
			drop.setNoPickUpDelay();
			drop.playerTouch(thief);
			HopperBlockEntity.addItem(chest, drop);
		}
		checks.check("other players cannot take protected drops", thief.getInventory().isEmpty(), thief.getInventory().toString());
		checks.check("hoppers cannot take protected drops", chest.isEmpty(), "taken");

		Piglin piglin = EntityTypes.PIGLIN.create(level, EntitySpawnReason.COMMAND);
		piglin.setPos(victim.position());
		piglin.setCanPickUpLoot(true);
		ItemEntity gold = new ItemEntity(level, victim.getX(), victim.getY(), victim.getZ(), new ItemStack(Items.GOLD_INGOT), 0, 0, 0);
		gold.setTarget(victim.getUUID());
		level.addFreshEntity(gold);
		checks.check("mobs ignore reserved items", wantedItem(level, piglin).isEmpty() && gold.hasPickUpDelay(), "wanted");
		gold.setTarget(null);
		checks.check("mobs still want ordinary items", wantedItem(level, piglin).filter(gold::equals).isPresent() && !gold.hasPickUpDelay(), "ignored");
		gold.discard();

		TestPlayer respawned = player(level, "Protected", base.offset(0, 0, 12));
		drops.forEach(drop -> drop.playerTouch(respawned));
		checks.check("the owner picks protected drops up after respawning", drops.stream().allMatch(ItemEntity::isRemoved)
				&& reserved.stream().allMatch(item -> held(respawned, item) == 1),
				respawned.getInventory().toString());
		drops.forEach(ItemEntity::discard);

		sharedDrops(level, base.offset(0, 0, 12), checks);

		ItemEntity loose = new ItemEntity(level, base.getX(), base.getY(), base.getZ(), new ItemStack(Items.DIAMOND));
		checks.check("hoppers still take ordinary drops", !loose.hasPickUpDelay() && HopperBlockEntity.addItem(chest, loose), "left");
	}

	/** {@code /pickup allow} and the end of the reserved time. */
	private static void sharedDrops(ServerLevel level, BlockPos at, Checks checks) {
		TestPlayer owner = player(level, "Protected", at);
		TestPlayer friend = player(level, "Friend", at);
		TestPlayer thief = player(level, "Thief", at);
		List<ItemEntity> first = deathDrops(level, owner);
		List<ItemEntity> second = deathDrops(level, owner);
		first.getFirst().playerTouch(friend);
		checks.check("a friend needs permission to take protected drops", held(friend, Items.DIAMOND_PICKAXE) == 0, "taken");

		togglePickup(level, owner, friend);
		togglePickup(level, owner, friend);
		first.getFirst().playerTouch(friend);
		checks.check("a second /pickup allow takes the permission away", held(friend, Items.DIAMOND_PICKAXE) == 0, "taken");

		togglePickup(level, owner, friend);
		first.getFirst().playerTouch(thief);
		checks.check("/pickup allow covers only the named player", thief.getInventory().isEmpty(), "taken");
		for (int i = 0; i < friend.getInventory().getContainerSize(); i++) friend.getInventory().setItem(i, new ItemStack(Items.DIRT, 64));
		first.getFirst().playerTouch(friend);
		friend.getInventory().clearContent();
		second.forEach(drop -> drop.playerTouch(friend));
		checks.check("a full inventory does not use up the permission, which covers every drop from one death",
				second.stream().allMatch(ItemEntity::isRemoved), owner.messages + " " + friend.getInventory());
		first.forEach(drop -> drop.playerTouch(friend));
		checks.check("the permission does not cover another death", first.stream().noneMatch(ItemEntity::isRemoved), "taken");
		togglePickup(level, owner, friend);
		first.forEach(drop -> drop.playerTouch(friend));
		checks.check("taking away a used permission does not give a new one", first.stream().noneMatch(ItemEntity::isRemoved), "taken");

		List<ItemEntity> third = deathDrops(level, owner);
		togglePickup(level, owner, friend);
		third.getFirst().playerTouch(friend);
		togglePickup(level, owner, friend);
		third.getLast().playerTouch(friend);
		checks.check("/pickup allow can stop a friend partway through collecting",
				third.getFirst().isRemoved() && !third.getLast().isRemoved(), owner.messages.toString());

		ItemEntity drop = first.getFirst();
		setField(drop, "age", 4799);
		drop.tick();
		drop.playerTouch(thief);
		checks.check("drops stay reserved for 4 minutes", thief.getInventory().isEmpty() && drop.getAge() == 4800, "age " + drop.getAge());
		drop.tick();
		checks.check("mobs may take drops after 4 minutes", !drop.hasPickUpDelay(), "still reserved");
		drop.playerTouch(thief);
		checks.check("anyone can take drops after 4 minutes", drop.isRemoved() && held(thief, Items.DIAMOND_PICKAXE) == 1, "not taken");
		ItemEntity last = first.getLast();
		setField(last, "age", 5999);
		last.tick();
		checks.check("drops despawn after 5 minutes", last.isRemoved(), "age " + last.getAge());

		ItemEntity given = new ItemEntity(level, at.getX(), at.getY(), at.getZ(), new ItemStack(Items.BREAD, 2), 0, 0, 0);
		given.setTarget(owner.getUUID());
		UUID death = UUID.randomUUID();
		ItemEntity firstDeath = taggedBread(level, at, owner, death);
		ItemEntity sameDeath = taggedBread(level, at, owner, death);
		ItemEntity otherDeath = taggedBread(level, at, owner, UUID.randomUUID());
		for (ItemEntity other : List.of(given, otherDeath, sameDeath)) invoke(ItemEntity.class, firstDeath, "tryToMerge", other);
		checks.check("only drops from the same death merge", given.getItem().getCount() == 2 && otherDeath.getItem().getCount() == 1
				&& firstDeath.getItem().getCount() + sameDeath.getItem().getCount() == 2 && firstDeath.isRemoved() != sameDeath.isRemoved(),
				given + " " + otherDeath + " " + firstDeath + " " + sameDeath);
		setField(given, "age", 4800);
		given.tick();
		given.playerTouch(thief);
		checks.check("items reserved by /give keep vanilla's rules", held(thief, Items.BREAD) == 0 && !given.isRemoved(), "taken");
	}

	private static void togglePickup(ServerLevel level, TestPlayer owner, TestPlayer friend) {
		List<ServerPlayer> online = level.getServer().getPlayerList().getPlayers();
		online.add(friend);
		try {
			level.getServer().getCommands().performPrefixedCommand(owner.createCommandSourceStack(), "pickup allow " + friend.getPlainTextName());
		} finally {
			online.remove(friend);
		}
	}

	private static ItemEntity taggedBread(ServerLevel level, BlockPos at, TestPlayer owner, UUID death) {
		ItemEntity bread = new ItemEntity(level, at.getX(), at.getY(), at.getZ(), new ItemStack(Items.BREAD), 0, 0, 0);
		bread.setTarget(owner.getUUID());
		bread.setAttached(DeathProtection.DEATH, death);
		return bread;
	}

	/** Kills {@code owner} with a pickaxe and an elytra, and returns those drops in that order, ready for pickup. */
	private static List<ItemEntity> deathDrops(ServerLevel level, TestPlayer owner) {
		AABB area = new AABB(owner.blockPosition()).inflate(4);
		List<ItemEntity> before = level.getEntitiesOfClass(ItemEntity.class, area);
		owner.getInventory().setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
		owner.getInventory().setItem(1, new ItemStack(Items.ELYTRA));
		owner.die(level.damageSources().genericKill());
		List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, area, drop -> !before.contains(drop));
		drops.forEach(ItemEntity::setNoPickUpDelay);
		return drops.stream().sorted(java.util.Comparator.comparing(drop -> drop.getItem().is(Items.ELYTRA))).toList();
	}

	private static Optional<ItemEntity> wantedItem(ServerLevel level, Piglin piglin) {
		invoke(NearestItemSensor.class, new NearestItemSensor(), "doTick", level, piglin);
		return piglin.getBrain().getMemory(MemoryModuleType.NEAREST_VISIBLE_WANTED_ITEM);
	}

	/** Vaults, trial spawners, bartering and brushing, which each roll loot through their own code. */
	private static void sources(ServerLevel level, BlockPos base, Checks checks) {
		int expected = (int) (4 * rate("minecraft:diamond"));
		TestPlayer looter = player(level, "Looter", base.offset(0, 0, 20));

		int vault = count(vaultLoot(level, base, looter, "sktest:four_diamonds"), Items.DIAMOND);
		checks.check("vault loot scales", vault == expected, vault + " diamonds");

		BlockPos spawnerPos = base.offset(8, 0, 20);
		level.setBlockAndUpdate(spawnerPos, Blocks.TRIAL_SPAWNER.defaultBlockState());
		clearDrops(level, spawnerPos);
		((TrialSpawnerBlockEntity) level.getBlockEntity(spawnerPos)).getTrialSpawner().ejectReward(level, spawnerPos, lootKey("sktest:four_diamonds"));
		int reward = collectDrops(level, spawnerPos, Items.DIAMOND, 3);
		checks.check("trial spawner rewards scale", reward == expected, reward + " diamonds");
		level.setBlockAndUpdate(spawnerPos, Blocks.AIR.defaultBlockState());

		Piglin piglin = EntityTypes.PIGLIN.create(level, EntitySpawnReason.COMMAND);
		@SuppressWarnings("unchecked")
		List<ItemStack> barter = (List<ItemStack>) invoke(PiglinAi.class, null, "getBarterResponseItems", piglin);
		checks.check("bartering scales", count(barter, Items.DIAMOND) == expected, barter.toString());

		int brushed = count(brush(level, base.offset(14, 0, 20), looter, "sktest:four_diamonds"), Items.DIAMOND);
		checks.check("brushed loot scales", brushed == expected, brushed + " diamonds");
	}

	/** Each roll of the test table has a 5% chance of a diamond, and each ominous vault a 7.5% chance of a heavy core. */
	private static void chances(ServerLevel level, BlockPos base, Checks checks) {
		double chance = ItemManagerModule.settings().rule(Identifier.parse("minecraft:diamond")).chancePercent().orElse(-1);
		TestPlayer looter = player(level, "Looter", base.offset(0, 0, 20));
		BlockPos chestPos = base.offset(0, 0, 24);
		int rolls = 200;
		int vaults = 0;
		int chests = 0;
		int brushed = 0;
		int cores = 0;
		int crossbows = 0;
		boolean single = true;
		for (int i = 0; i < rolls; i++) {
			List<ItemStack> loot = vaultLoot(level, base, looter, "sktest:rare_diamond");
			single &= loot.size() <= 1;
			vaults += count(loot, Items.DIAMOND);
			ChestBlockEntity chest = chest(level, chestPos);
			chest.setLootTable(lootKey("sktest:rare_diamond"), i + 1L);
			chest.unpackLootTable(looter);
			chests += chest.countItem(Items.DIAMOND);
			ChestBlockEntity outpost = chest(level, chestPos);
			// Neighbouring seeds give nearly the same first roll, so spread them out.
			outpost.setLootTable(lootKey("minecraft:chests/pillager_outpost"), (i + 1L) * 0x9E3779B97F4A7C15L);
			outpost.unpackLootTable(looter);
			crossbows += outpost.countItem(Items.CROSSBOW);
			brushed += count(brush(level, base.offset(14, 0, 20), looter, "sktest:rare_diamond"), Items.DIAMOND);
			cores += count(vaultLoot(level, base, looter, "minecraft:chests/trial_chambers/reward_ominous"), Items.HEAVY_CORE);
		}
		int[] seen = {vaults, chests, brushed, cores};
		boolean ok = Arrays.stream(seen).allMatch(found -> {
			if (chance < 0) return found > 0 && found < 50;
			if (chance == 50) return found >= 65 && found <= 135;
			return found == (chance == 0 ? 0 : rolls);
		});
		boolean outpostOk = chance < 0 || chance == 50 ? crossbows >= 65 && crossbows <= 135 : crossbows == (chance == 0 ? 0 : rolls);
		checks.check("outpost chest crossbow chance " + chance, outpostOk, crossbows + " of " + rolls);
		checks.check("chance " + chance + " applies to vaults, chests, brushing and heavy cores", ok, Arrays.toString(seen) + " of " + rolls);
		checks.check("extra tries replace the roll instead of adding to it", single, "a vault gave several stacks");

		BlockPos stonePos = base.offset(8, 0, 24);
		clearDrops(level, stonePos);
		level.setBlockAndUpdate(stonePos, Blocks.STONE.defaultBlockState());
		looter.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
		looter.gameMode.destroyBlock(stonePos);
		checks.check("a chance never adds an item to loot without it", collectDrops(level, stonePos, Items.DIAMOND, 3) == 0, "stone dropped diamonds");
		clearDrops(level, stonePos);
	}

	@SuppressWarnings("unchecked")
	private static List<ItemStack> vaultLoot(ServerLevel level, BlockPos at, TestPlayer looter, String table) {
		ItemStack key = new ItemStack(Items.OMINOUS_TRIAL_KEY);
		VaultConfig config = new VaultConfig(lootKey(table), 4, 4.5, key, Optional.empty());
		return (List<ItemStack>) invoke(VaultBlockEntity.Server.class, null, "resolveItemsToEject", level, config, at, looter, key);
	}

	/** Brushes one suspicious sand block to completion and returns what fell out. */
	private static List<ItemStack> brush(ServerLevel level, BlockPos at, TestPlayer player, String table) {
		level.setBlockAndUpdate(at, Blocks.SUSPICIOUS_SAND.defaultBlockState());
		BrushableBlockEntity sand = (BrushableBlockEntity) level.getBlockEntity(at);
		sand.setLootTable(lootKey(table), 0L);
		invoke(BrushableBlockEntity.class, sand, "dropContent", level, player, new ItemStack(Items.BRUSH));
		level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
		List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(3));
		List<ItemStack> stacks = drops.stream().map(drop -> drop.getItem().copy()).toList();
		drops.forEach(ItemEntity::discard);
		return stacks;
	}

	private static int count(List<ItemStack> stacks, Item item) {
		return stacks.stream().filter(stack -> stack.is(item)).mapToInt(ItemStack::getCount).sum();
	}

	private static Object invoke(Class<?> owner, Object target, String name, Object... arguments) {
		try {
			Method method = Arrays.stream(owner.getDeclaredMethods()).filter(found -> found.getName().equals(name)).findFirst().orElseThrow();
			method.setAccessible(true);
			return method.invoke(target, arguments);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private static ResourceKey<LootTable> lootKey(String id) {
		return ResourceKey.create(Registries.LOOT_TABLE, Identifier.parse(id));
	}

	private static void setField(Object target, String name, int value) {
		try {
			Field field = target.getClass().getDeclaredField(name);
			field.setAccessible(true);
			field.setInt(target, value);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	// --- IM-3 -----------------------------------------------------------------------------------

	/** Expects caps of 16 on diamonds, oak planks and oak logs, and 0 on water buckets. */
	private static void limits(ServerLevel level, BlockPos base, Checks checks) {
		BlockPos chestPos = base.offset(10, 0, 0);
		TestPlayer pat = player(level, "Pat", chestPos.offset(0, 0, 2));

		ChestBlockEntity chest = chest(level, chestPos);
		chest.setItem(0, new ItemStack(Items.DIAMOND, 8));
		pat.getInventory().setItem(9, new ItemStack(Items.DIAMOND, 14));
		AbstractContainerMenu menu = pat.use(level, chestPos);
		menu.clicked(0, 0, ContainerInput.PICKUP, pat);
		checks.check("chest pickup takes what fits", held(pat, Items.DIAMOND) == 16 && chest.getItem(0).getCount() == 6,
				"held " + held(pat, Items.DIAMOND) + ", chest " + chest.getItem(0));
		pat.closeContainer();

		chest = chest(level, chestPos);
		chest.setItem(0, new ItemStack(Items.DIAMOND, 8));
		pat.getInventory().clearContent();
		pat.getInventory().setItem(9, new ItemStack(Items.DIAMOND, 14));
		menu = pat.use(level, chestPos);
		menu.clicked(0, 0, ContainerInput.QUICK_MOVE, pat);
		checks.check("shift-click from a chest moves what fits", held(pat, Items.DIAMOND) == 16 && chest.getItem(0).getCount() == 6,
				"held " + held(pat, Items.DIAMOND) + ", chest " + chest.getItem(0));
		menu.clicked(0, 0, ContainerInput.QUICK_MOVE, pat);
		menu.clicked(0, 0, ContainerInput.PICKUP, pat);
		checks.check("at the cap, chest transfers leave the slot alone", held(pat, Items.DIAMOND) == 16 && chest.getItem(0).getCount() == 6,
				"held " + held(pat, Items.DIAMOND) + ", chest " + chest.getItem(0));
		menu.clicked(27, 0, ContainerInput.PICKUP, pat);
		menu.clicked(1, 0, ContainerInput.PICKUP, pat);
		checks.check("depositing works at the cap", chest.getItem(1).getCount() == 16 && held(pat, Items.DIAMOND) == 0,
				"chest " + chest.getItem(1) + ", held " + held(pat, Items.DIAMOND));
		menu.clicked(1, 0, ContainerInput.QUICK_MOVE, pat);
		checks.check("shift-click takes a whole stack that exactly fits", chest.getItem(1).isEmpty() && held(pat, Items.DIAMOND) == 16,
				"chest " + chest.getItem(1) + ", held " + held(pat, Items.DIAMOND));
		pat.closeContainer();

		chest = chest(level, chestPos);
		chest.setItem(0, shulkerWith(new ItemStack(Items.DIAMOND, 5)));
		pat.getInventory().clearContent();
		pat.getInventory().setItem(9, new ItemStack(Items.DIAMOND, 14));
		menu = pat.use(level, chestPos);
		menu.clicked(0, 0, ContainerInput.PICKUP, pat);
		menu.clicked(0, 0, ContainerInput.QUICK_MOVE, pat);
		menu.clicked(0, 1, ContainerInput.SWAP, pat);
		boolean boxStayed = chest.getItem(0).is(Items.SHULKER_BOX) && pat.getInventory().countItem(Items.SHULKER_BOX) == 0 && menu.getCarried().isEmpty();
		checks.check("a filled box that would breach a cap stays in its source", boxStayed, "chest " + chest.getItem(0) + ", carried " + menu.getCarried());
		pat.closeContainer();

		TestPlayer over = player(level, "Over", chestPos.offset(2, 0, 2));
		over.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 20));
		AbstractContainerMenu inventory = over.inventoryMenu;
		inventory.clicked(36, 0, ContainerInput.PICKUP, over);
		inventory.clicked(20, 0, ContainerInput.PICKUP, over);
		checks.check("rearranging above a lowered cap is allowed", over.getInventory().getItem(20).getCount() == 20 && held(over, Items.DIAMOND) == 20,
				"slot 20 " + over.getInventory().getItem(20));

		BlockPos ground = chestPos.offset(0, 0, 5);
		TestPlayer finder = player(level, "Finder", ground);
		finder.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 14));
		ItemEntity loose = new ItemEntity(level, ground.getX() + 0.5, ground.getY(), ground.getZ() + 0.5, new ItemStack(Items.DIAMOND, 8));
		loose.setNoPickUpDelay();
		level.addFreshEntity(loose);
		loose.playerTouch(finder);
		checks.check("ground pickup takes what fits and leaves the rest", held(finder, Items.DIAMOND) == 16 && loose.getItem().getCount() == 6 && loose.isAlive(),
				"held " + held(finder, Items.DIAMOND) + ", left " + loose.getItem());
		for (int i = 0; i < 5; i++) loose.playerTouch(finder);
		checks.check("repeated blocked pickups leave the same items", held(finder, Items.DIAMOND) == 16 && loose.getItem().getCount() == 6,
				"held " + held(finder, Items.DIAMOND) + ", left " + loose.getItem());
		TestPlayer other = player(level, "Other", ground);
		loose.playerTouch(other);
		checks.check("another player can collect what was left", held(other, Items.DIAMOND) == 6 && !loose.isAlive(),
				"other " + held(other, Items.DIAMOND));

		TestPlayer creative = player(level, "Creative", ground);
		creative.setGameMode(GameType.CREATIVE);
		creative.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 16));
		ItemEntity gift = new ItemEntity(level, ground.getX() + 0.5, ground.getY(), ground.getZ() + 0.5, new ItemStack(Items.DIAMOND, 8));
		gift.setNoPickUpDelay();
		level.addFreshEntity(gift);
		gift.playerTouch(creative);
		checks.check("creative players are outside the cap", held(creative, Items.DIAMOND) == 24, "held " + held(creative, Items.DIAMOND));

		crafting(level, base.offset(10, 0, 10), checks);
		trade(level, base.offset(10, 0, 15), checks);

		TestPlayer filler = player(level, "Filler", base.offset(10, 0, 20));
		ItemStack bucket = new ItemStack(Items.BUCKET);
		ItemStack result = ItemUtils.createFilledResult(bucket, filler, new ItemStack(Items.WATER_BUCKET));
		int buckets = collectDrops(level, filler.blockPosition(), Items.WATER_BUCKET, 3);
		checks.check("an item-use result past a cap drops at the feet", result.isEmpty() && bucket.isEmpty() && buckets == 1,
				"returned " + result + ", dropped " + buckets);
	}

	private static void crafting(ServerLevel level, BlockPos at, Checks checks) {
		int[][] cases = {{14, 1, 16, 2, 0}, {10, 5, 16, 2, 3}, {16, 1, 16, 4, 0}};
		for (int[] c : cases) {
			clearDrops(level, at);
			TestPlayer crafter = player(level, "Crafter", at);
			crafter.getInventory().setItem(9, new ItemStack(Items.OAK_PLANKS, c[0]));
			AbstractContainerMenu grid = crafter.inventoryMenu;
			grid.getSlot(1).set(new ItemStack(Items.OAK_LOG, c[1]));
			grid.clicked(0, 0, ContainerInput.QUICK_MOVE, crafter);
			int planks = held(crafter, Items.OAK_PLANKS);
			int dropped = collectDrops(level, at, Items.OAK_PLANKS, 4);
			int logs = grid.getSlot(1).getItem().getCount();
			checks.check("shift-craft at " + c[0] + " of 16 planks with " + c[1] + " logs",
					planks == c[2] && dropped == c[3] && logs == c[4],
					"held " + planks + ", dropped " + dropped + ", logs left " + logs);
			checks.check("crafted plus dropped equals produced at " + c[0], planks + dropped - c[0] == (c[1] - logs) * 4,
					"held " + planks + ", dropped " + dropped);
			grid.getSlot(1).set(ItemStack.EMPTY);
		}
	}

	private static void trade(ServerLevel level, BlockPos at, Checks checks) {
		clearDrops(level, at);
		TestPlayer trader = player(level, "Trader", at);
		trader.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 14));
		Villager villager = new Villager(EntityTypes.VILLAGER, level);
		villager.setPos(at.getX() + 2.5, at.getY(), at.getZ() + 0.5);
		MerchantOffers offers = new MerchantOffers();
		MerchantOffer offer = new MerchantOffer(new ItemCost(Items.EMERALD, 1), new ItemStack(Items.DIAMOND, 5), 10, 1, 0.05f);
		offers.add(offer);
		villager.setOffers(offers);
		villager.setTradingPlayer(trader);
		MerchantMenu menu = new MerchantMenu(1, trader.getInventory(), villager);
		trader.containerMenu = menu;
		menu.getSlot(0).set(new ItemStack(Items.EMERALD, 4));
		menu.clicked(2, 0, ContainerInput.QUICK_MOVE, trader);
		int diamonds = held(trader, Items.DIAMOND);
		int dropped = collectDrops(level, at, Items.DIAMOND, 4);
		int emeralds = menu.getSlot(0).getItem().getCount();
		checks.check("villager trade delivers what fits, drops the rest and stops", diamonds == 16 && dropped == 3 && emeralds == 3 && offer.getUses() == 1,
				"held " + diamonds + ", dropped " + dropped + ", emeralds " + emeralds + ", uses " + offer.getUses());
		trader.closeContainer();
		villager.setTradingPlayer(null);
	}

	/** Expects Locksmith on and a cap of 16 logs. A cap of 0 is set by the script for the second run. */
	private static void shop(ServerLevel level, BlockPos base, Checks checks) {
		int cap = ItemManagerModule.settings().rule(Identifier.parse("minecraft:oak_log")).limit().orElse(-1);
		TestPlayer owner = player(level, "Owner", base.offset(0, 0, 3));
		BlockPos pos = base;
		SkTestKit.place(level, owner, SkTestKit.namedChest("2 diamond"), pos);
		ShopRecord record = ShopStorage.get(level).getShop(level.dimension(), pos).orElse(null);
		if (record == null) {
			checks.fail("shop created", "no shop at " + pos + ", messages " + owner.messages);
			return;
		}
		ChestBlockEntity chest = (ChestBlockEntity) level.getBlockEntity(pos);
		chest.setItem(0, new ItemStack(Items.OAK_LOG, 5));
		chest.setItem(1, new ItemStack(Items.OAK_LOG, 5));
		BlockPos feet = base.offset(0, 0, -3);
		clearDrops(level, feet);
		TestPlayer buyer = player(level, "Buyer", feet);
		buyer.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 1));
		if (cap > 0) buyer.getInventory().setItem(1, new ItemStack(Items.OAK_LOG, cap - 2));
		AbstractContainerMenu menu = buyer.use(level, pos);
		if (!(menu instanceof BuyScreenHandler)) {
			checks.fail("buyer opens shop", "got " + menu);
			return;
		}
		menu.clicked(0, 0, ContainerInput.PICKUP, buyer);
		checks.check("insufficient funds change nothing", chest.getItem(0).is(Items.OAK_LOG) && chest.getItem(0).getCount() == 5
				&& held(buyer, Items.DIAMOND) == 1 && collectDrops(level, feet, Items.OAK_LOG, 4) == 0, "chest " + chest.getItem(0));

		buyer.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 2));
		int logsBefore = held(buyer, Items.OAK_LOG);
		menu.clicked(0, 0, ContainerInput.PICKUP, buyer);
		int delivered = held(buyer, Items.OAK_LOG) - logsBefore;
		int dropped = collectDrops(level, feet, Items.OAK_LOG, 4);
		int expectedDelivered = cap > 0 ? 2 : 0;
		checks.check("capped purchase delivers " + expectedDelivered + " and drops " + (5 - expectedDelivered),
				delivered == expectedDelivered && dropped == 5 - expectedDelivered, "delivered " + delivered + ", dropped " + dropped);
		checks.check("capped purchase charges once", chest.getItem(0).is(Items.DIAMOND) && chest.getItem(0).getCount() == 2
				&& held(buyer, Items.DIAMOND) == 0, "chest " + chest.getItem(0) + ", buyer diamonds " + held(buyer, Items.DIAMOND));
		checks.check("buy screen shows the payment after the purchase", menu.getSlot(0).getItem().is(Items.DIAMOND), "slot 0 shows " + menu.getSlot(0).getItem());

		TestPlayer late = player(level, "Late", feet.offset(2, 0, 0));
		late.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 2));
		AbstractContainerMenu lateMenu = late.use(level, pos);
		chest.setItem(1, ItemStack.EMPTY);
		lateMenu.clicked(1, 0, ContainerInput.PICKUP, late);
		checks.check("buying stock someone else just took changes nothing", held(late, Items.DIAMOND) == 2 && chest.getItem(1).isEmpty()
				&& collectDrops(level, feet, Items.OAK_LOG, 6) == 0, "late diamonds " + held(late, Items.DIAMOND));
		buyer.closeContainer();
		late.closeContainer();
		owner.gameMode.destroyBlock(pos);
	}

	/** Reports how the storage switches count a carried shulker box and bundle under a diamond cap of 16. */
	private static void storage(ServerLevel level, BlockPos base, Checks checks) {
		ItemManagerSettings settings = ItemManagerModule.settings();
		BlockPos at = base.offset(-10, 0, 0);
		TestPlayer pat = player(level, "Pat", at);
		pat.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 10));
		pat.getInventory().setItem(1, shulkerWith(new ItemStack(Items.DIAMOND, 4)));
		ItemStack bundle = new ItemStack(Items.BUNDLE);
		bundle.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(ItemStackTemplate.fromNonEmptyStack(new ItemStack(Items.DIAMOND, 2)))));
		pat.getInventory().setItem(2, bundle);
		int counted = 10 + (settings.countShulkers() ? 4 : 0) + (settings.countBundles() ? 2 : 0);
		ItemEntity loose = new ItemEntity(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, new ItemStack(Items.DIAMOND, 8));
		loose.setNoPickUpDelay();
		level.addFreshEntity(loose);
		loose.playerTouch(pat);
		int taken = pat.getInventory().countItem(Items.DIAMOND) - 10;
		checks.check("bundles " + settings.countBundles() + ", shulkers " + settings.countShulkers() + ": pickup counts " + counted,
				taken == Math.min(8, 16 - counted), "took " + taken);
		loose.discard();
	}

	/** After the diamond cap is reset: excess left on the ground can be collected. */
	private static void collect(ServerLevel level, BlockPos base, Checks checks) {
		BlockPos at = base.offset(-10, 0, 5);
		TestPlayer pat = player(level, "Pat", at);
		pat.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 14));
		ItemEntity loose = new ItemEntity(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, new ItemStack(Items.DIAMOND, 8));
		loose.setNoPickUpDelay();
		level.addFreshEntity(loose);
		loose.playerTouch(pat);
		checks.check("after reset the excess can be collected", held(pat, Items.DIAMOND) == 22 && !loose.isAlive(), "held " + held(pat, Items.DIAMOND));
	}

	/**
	 * Acquisition routes outside plain clicks and pickups. Expects limits gold_ingot 66, and 0 for
	 * glass_bottle, emerald, bucket, enchanted_book, writable_book and book.
	 */
	private static void guard(ServerLevel level, BlockPos base, Checks checks) {
		BlockPos at = base.offset(-10, 0, -10);

		TestPlayer full = player(level, "Full", at);
		full.getInventory().setItem(0, new ItemStack(Items.GOLD_INGOT, 63));
		for (int slot = 1; slot < 36; slot++) full.getInventory().setItem(slot, new ItemStack(Items.STONE, 64));
		ItemEntity gold = new ItemEntity(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, new ItemStack(Items.GOLD_INGOT, 8));
		gold.setNoPickUpDelay();
		level.addFreshEntity(gold);
		gold.playerTouch(full);
		checks.check("a pickup that only partly fits the inventory takes exactly what it inserts",
				held(full, Items.GOLD_INGOT) == 64 && gold.getItem().getCount() == 7, "held " + held(full, Items.GOLD_INGOT) + ", left " + gold.getItem());
		gold.discard();
		full.getInventory().clearContent();

		BlockPos craftAt = at.offset(4, 0, 0);
		clearDrops(level, craftAt);
		TestPlayer cook = player(level, "Cook", craftAt);
		cook.inventoryMenu.getSlot(1).set(new ItemStack(Items.HONEY_BOTTLE));
		boolean offered = cook.inventoryMenu.getSlot(0).getItem().is(Items.SUGAR);
		cook.inventoryMenu.clicked(0, 0, ContainerInput.THROW, cook);
		int sugar = collectDrops(level, craftAt, Items.SUGAR, 6);
		int bottles = collectDrops(level, craftAt, Items.GLASS_BOTTLE, 6);
		checks.check("a thrown craft whose remainder breaks a cap drops the remainder and keeps the ingredient spent",
				offered && sugar == 3 && bottles == 1 && held(cook, Items.GLASS_BOTTLE) == 0 && held(cook, Items.HONEY_BOTTLE) == 0
						&& cook.inventoryMenu.getSlot(1).getItem().isEmpty(),
				"offered " + offered + ", sugar " + sugar + ", bottles dropped " + bottles + ", grid " + cook.inventoryMenu.getSlot(1).getItem());

		BlockPos shelfPos = at.offset(8, 0, 0);
		level.setBlockAndUpdate(shelfPos, Blocks.OAK_SHELF.defaultBlockState());
		clearDrops(level, shelfPos);
		var shelf = (net.minecraft.world.level.block.entity.ShelfBlockEntity) level.getBlockEntity(shelfPos);
		int shelfSlot = hitSlot(level, shelfPos);
		shelf.setItem(shelfSlot, new ItemStack(Items.EMERALD));
		TestPlayer browser = player(level, "Browser", shelfPos.offset(0, 0, 2));
		face(browser, level, shelfPos);
		int emeralds = collectDrops(level, shelfPos, Items.EMERALD, 4);
		checks.check("taking from a shelf stays within the caps", held(browser, Items.EMERALD) == 0 && emeralds == 1,
				"held " + held(browser, Items.EMERALD) + ", dropped " + emeralds);

		BlockPos milkAt = at.offset(12, 0, 0);
		clearDrops(level, milkAt);
		TestPlayer drinker = player(level, "Drinker", milkAt);
		drinker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MILK_BUCKET));
		drinker.finishUsing(InteractionHand.MAIN_HAND);
		int buckets = collectDrops(level, milkAt, Items.BUCKET, 4);
		checks.check("the last milk bucket leaves its bucket at the feet when buckets are capped",
				drinker.getMainHandItem().isEmpty() && held(drinker, Items.BUCKET) == 0 && buckets == 1,
				"hand " + drinker.getMainHandItem() + ", dropped " + buckets);

		BlockPos table = at.offset(0, 0, 6);
		level.setBlockAndUpdate(table, Blocks.ENCHANTING_TABLE.defaultBlockState());
		clearDrops(level, table);
		TestPlayer scholar = player(level, "Scholar", table.offset(0, 0, 1));
		scholar.experienceLevel = 30;
		EnchantmentMenu menu = new EnchantmentMenu(1, scholar.getInventory(), ContainerLevelAccess.create(level, table));
		scholar.containerMenu = menu;
		menu.getSlot(1).set(new ItemStack(Items.LAPIS_LAZULI, 3));
		menu.getSlot(0).set(new ItemStack(Items.BOOK));
		scholar.connection.handleContainerButtonClick(new net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket(1, 0));
		int books = collectDrops(level, table, Items.ENCHANTED_BOOK, 4);
		checks.check("enchanting a book into a capped enchanted book drops the result",
				scholar.experienceLevel < 30 && menu.getSlot(0).getItem().isEmpty() && books == 1,
				"levels " + scholar.experienceLevel + ", slot " + menu.getSlot(0).getItem() + ", dropped " + books);
		scholar.closeContainer();

		BlockPos lecternPos = at.offset(4, 0, 6);
		level.setBlockAndUpdate(lecternPos, Blocks.LECTERN.defaultBlockState());
		clearDrops(level, lecternPos);
		net.minecraft.world.level.block.LecternBlock.tryPlaceBook(null, level, lecternPos, level.getBlockState(lecternPos), new ItemStack(Items.WRITABLE_BOOK));
		var lectern = (net.minecraft.world.level.block.entity.LecternBlockEntity) level.getBlockEntity(lecternPos);
		TestPlayer reader = player(level, "Reader", lecternPos.offset(0, 0, 1));
		AbstractContainerMenu lecternMenu = reader.use(level, lecternPos);
		if (lecternMenu != null) reader.connection.handleContainerButtonClick(new net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket(lecternMenu.containerId, 3));
		checks.check("a blocked lectern take leaves the book on the lectern",
				lecternMenu != null && lectern.hasBook() && held(reader, Items.WRITABLE_BOOK) == 0 && collectDrops(level, lecternPos, Items.WRITABLE_BOOK, 4) == 0,
				"menu " + lecternMenu + ", lectern has book " + lectern.hasBook());
		reader.closeContainer();

		BlockPos bookshelfPos = at.offset(8, 0, 6);
		level.setBlockAndUpdate(bookshelfPos, Blocks.CHISELED_BOOKSHELF.defaultBlockState());
		clearDrops(level, bookshelfPos);
		var bookshelf = (net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity) level.getBlockEntity(bookshelfPos);
		int bookSlot = hitSlot(level, bookshelfPos);
		bookshelf.setItem(bookSlot, new ItemStack(Items.BOOK));
		TestPlayer librarian = player(level, "Librarian", bookshelfPos.offset(0, 0, 2));
		face(librarian, level, bookshelfPos);
		checks.check("a blocked chiseled bookshelf take leaves the book on the shelf",
				bookshelf.getItem(bookSlot).is(Items.BOOK) && held(librarian, Items.BOOK) == 0 && collectDrops(level, bookshelfPos, Items.BOOK, 4) == 0,
				"shelf " + bookshelf.getItem(bookSlot));
	}

	private static BlockHitResultHolder front(ServerLevel level, BlockPos pos) {
		var state = level.getBlockState(pos);
		var facing = state.getValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING);
		var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos).relative(facing, 0.5), facing, pos, false);
		return new BlockHitResultHolder(hit, facing);
	}

	private record BlockHitResultHolder(net.minecraft.world.phys.BlockHitResult hit, net.minecraft.core.Direction facing) {
	}

	private static int hitSlot(ServerLevel level, BlockPos pos) {
		BlockHitResultHolder front = front(level, pos);
		var block = (net.minecraft.world.level.block.SelectableSlotContainer) level.getBlockState(pos).getBlock();
		return block.getHitSlot(front.hit(), front.facing()).orElseThrow();
	}

	/** Uses the block's front face empty-handed, at the slot {@link #hitSlot} names. */
	private static void face(TestPlayer player, ServerLevel level, BlockPos pos) {
		player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
		player.gameMode.useItemOn(player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, front(level, pos).hit());
	}

	// --- IM-4 -----------------------------------------------------------------------------------

	/** Expects {@code /im enchant diamond_sword false}. Toggles the rule through the real command. */
	private static void enchant(MinecraftServer server, ServerLevel level, BlockPos base, Checks checks) {
		BlockPos table = base.offset(0, 0, -10);
		level.setBlockAndUpdate(table, Blocks.ENCHANTING_TABLE.defaultBlockState());
		TestPlayer pat = player(level, "Pat", table.offset(0, 0, 2));
		pat.experienceLevel = 30;
		EnchantmentMenu menu = new EnchantmentMenu(1, pat.getInventory(), ContainerLevelAccess.create(level, table));
		pat.containerMenu = menu;
		menu.getSlot(1).set(new ItemStack(Items.LAPIS_LAZULI, 3));
		menu.getSlot(0).set(new ItemStack(Items.DIAMOND_SWORD));
		checks.check("table offers nothing for a blocked sword", Arrays.stream(menu.costs).allMatch(cost -> cost == 0), "costs " + Arrays.toString(menu.costs));
		boolean clicked = menu.clickMenuButton(pat, 0);
		checks.check("blocked table click costs nothing", !clicked && pat.experienceLevel == 30 && menu.getSlot(1).getItem().getCount() == 3
				&& !EnchantmentHelper.hasAnyEnchantments(menu.getSlot(0).getItem()), "clicked " + clicked + ", levels " + pat.experienceLevel);

		menu.getSlot(0).set(new ItemStack(Items.BOOK));
		checks.check("a sword rule leaves books enchantable", menu.costs[0] > 0, "costs " + Arrays.toString(menu.costs));

		command(server, "im enchant diamond_sword true");
		menu.getSlot(0).set(new ItemStack(Items.DIAMOND_SWORD));
		checks.check("allowed sword gets vanilla offers", menu.costs[0] > 0, "costs " + Arrays.toString(menu.costs));
		command(server, "im enchant diamond_sword false");
		clicked = menu.clickMenuButton(pat, 0);
		checks.check("a stale offer after the rule changed is refused", !clicked && pat.experienceLevel == 30 && menu.getSlot(1).getItem().getCount() == 3,
				"clicked " + clicked + ", levels " + pat.experienceLevel);
		command(server, "im enchant diamond_sword true");
		menu.slotsChanged(menu.getSlot(0).container);
		clicked = menu.clickMenuButton(pat, 0);
		checks.check("allowed enchanting works and costs as usual", clicked && EnchantmentHelper.hasAnyEnchantments(menu.getSlot(0).getItem())
				&& menu.getSlot(1).getItem().getCount() == 2, "clicked " + clicked);
		pat.closeContainer();
		command(server, "im enchant diamond_sword false");

		pat.experienceLevel = 30;
		AnvilMenu anvil = new AnvilMenu(1, pat.getInventory(), ContainerLevelAccess.create(level, table));
		pat.containerMenu = anvil;
		ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
		book.set(DataComponents.STORED_ENCHANTMENTS, enchanted(level, Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3).get(DataComponents.ENCHANTMENTS));
		checks.check("anvil: book on blocked sword shows no result", anvilResult(anvil, new ItemStack(Items.DIAMOND_SWORD), book.copy(), null).isEmpty(), "result shown");
		anvil.clicked(2, 0, ContainerInput.PICKUP, pat);
		checks.check("anvil: blocked result costs nothing", pat.experienceLevel == 30 && anvil.getSlot(1).getItem().is(Items.ENCHANTED_BOOK) && anvil.getCarried().isEmpty(),
				"levels " + pat.experienceLevel + ", book " + anvil.getSlot(1).getItem());

		checks.check("anvil: combining onto a plain blocked sword shows no result",
				anvilResult(anvil, new ItemStack(Items.DIAMOND_SWORD), enchanted(level, Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3), null).isEmpty(), "result shown");
		checks.check("anvil: raising a level on a blocked sword shows no result",
				anvilResult(anvil, enchanted(level, Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3), enchanted(level, Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3), null).isEmpty(),
				"result shown");

		ItemStack worn = enchanted(level, Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3);
		worn.setDamageValue(500);
		ItemStack repaired = anvilResult(anvil, worn.copy(), new ItemStack(Items.DIAMOND), null);
		checks.check("anvil: repairing keeps existing enchantments", !repaired.isEmpty() && repaired.getDamageValue() < 500
				&& EnchantmentHelper.getEnchantmentsForCrafting(repaired).getLevel(enchantment(level, Enchantments.SHARPNESS)) == 3, "result " + repaired);
		ItemStack combinedRepair = anvilResult(anvil, worn.copy(), new ItemStack(Items.DIAMOND_SWORD), null);
		checks.check("anvil: combining with a plain sword repairs", !combinedRepair.isEmpty(), "no result");
		ItemStack renamed = anvilResult(anvil, worn.copy(), ItemStack.EMPTY, "Blade");
		checks.check("anvil: renaming is allowed", "Blade".equals(renamed.getHoverName().getString()), "result " + renamed);
		ItemStack books = anvilResult(anvil, book.copy(), book.copy(), null);
		checks.check("anvil: books combine under a sword rule", !books.isEmpty(), "no result");

		command(server, "im enchant diamond_sword true");
		ItemStack allowed = anvilResult(anvil, new ItemStack(Items.DIAMOND_SWORD), book.copy(), null);
		checks.check("anvil: allowed sword takes the book", !allowed.isEmpty(), "no result");
		command(server, "im enchant diamond_sword false");
		anvil.clicked(2, 0, ContainerInput.QUICK_MOVE, pat);
		checks.check("anvil: a stale result after the rule changed cannot be taken", pat.experienceLevel == 30
				&& pat.getInventory().countItem(Items.DIAMOND_SWORD) == 0 && anvil.getSlot(1).getItem().is(Items.ENCHANTED_BOOK),
				"levels " + pat.experienceLevel);
		pat.closeContainer();

		enchantLimits(server, level, table, pat, book, checks);
	}

	private static void enchantLimits(MinecraftServer server, ServerLevel level, BlockPos table, TestPlayer pat, ItemStack sharpnessBook, Checks checks) {
		var enchantments = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
		command(server, "im enchant diamond_sword reset");
		command(server, "im enchant diamond_sword sharpness 2");
		command(server, "im enchant diamond_sword minecraft:unbreaking 0");
		int sharp = 0;
		int purchases = 0;
		boolean previewOk = true;
		boolean resultOk = true;
		boolean agree = true;
		for (int seed = 0; seed < 200; seed++) {
			pat.experienceLevel = 30;
			EnchantmentMenu menu = new EnchantmentMenu(1, pat.getInventory(), ContainerLevelAccess.create(level, table));
			pat.containerMenu = menu;
			menu.setData(3, seed);
			menu.getSlot(1).set(new ItemStack(Items.LAPIS_LAZULI, 3));
			menu.getSlot(0).set(new ItemStack(Items.DIAMOND_SWORD));
			for (int i = 0; i < 3; i++) {
				if (menu.costs[i] == 0) continue;
				Holder<Enchantment> clue = enchantments.asHolderIdMap().byId(menu.enchantClue[i]);
				previewOk &= clue != null && !clue.is(Enchantments.UNBREAKING) && !(clue.is(Enchantments.SHARPNESS) && menu.levelClue[i] > 2);
			}
			if (menu.costs[2] == 0) continue;
			Holder<Enchantment> offered = enchantments.asHolderIdMap().byId(menu.enchantClue[2]);
			int offeredLevel = menu.levelClue[2];
			if (!menu.clickMenuButton(pat, 2)) continue;
			purchases++;
			var got = EnchantmentHelper.getEnchantmentsForCrafting(menu.getSlot(0).getItem());
			int sharpness = got.getLevel(enchantment(level, Enchantments.SHARPNESS));
			if (sharpness > 0) sharp++;
			agree &= offered != null && got.getLevel(offered) == offeredLevel;
			resultOk &= !got.isEmpty() && sharpness <= 2 && got.getLevel(enchantment(level, Enchantments.UNBREAKING)) == 0;
		}
		checks.check("limits: table previews respect them", previewOk, "a preview broke a limit");
		checks.check("limits: the table gives what it previews", agree && purchases > 0, "a purchase differed from its preview");
		checks.check("limits: table results respect them", resultOk && purchases > 0 && sharp > 0, purchases + " purchases, " + sharp + " with Sharpness");

		for (var key : enchantments.registryKeySet()) command(server, "im enchant diamond_sword " + key.identifier() + " 0");
		pat.experienceLevel = 30;
		EnchantmentMenu none = new EnchantmentMenu(1, pat.getInventory(), ContainerLevelAccess.create(level, table));
		none.getSlot(1).set(new ItemStack(Items.LAPIS_LAZULI, 3));
		none.getSlot(0).set(new ItemStack(Items.DIAMOND_SWORD));
		checks.check("limits: a table with nothing left to roll offers nothing", Arrays.stream(none.costs).allMatch(cost -> cost == 0)
				&& !none.clickMenuButton(pat, 0) && pat.experienceLevel == 30, "costs " + Arrays.toString(none.costs));
		command(server, "im reset diamond_sword");
		none.slotsChanged(none.getSlot(0).container);
		checks.check("/im reset brings the offers back", none.costs[0] > 0, "costs " + Arrays.toString(none.costs));
		for (var key : enchantments.registryKeySet()) command(server, "im enchant diamond_sword " + key.identifier() + " 0");
		none.clickMenuButton(pat, 0);
		checks.check("limits: a stale offer spends nothing after limits tighten", pat.experienceLevel == 30 && none.getSlot(1).getItem().getCount() == 3
				&& !EnchantmentHelper.hasAnyEnchantments(none.getSlot(0).getItem()), "levels " + pat.experienceLevel);
		command(server, "im reset diamond_sword");

		AnvilMenu anvil = new AnvilMenu(1, pat.getInventory(), ContainerLevelAccess.create(level, table));
		pat.containerMenu = anvil;
		command(server, "im enchant diamond_sword sharpness 2");
		checks.check("limits: anvil refuses a level over the limit",
				anvilResult(anvil, new ItemStack(Items.DIAMOND_SWORD), sharpnessBook.copy(), null).isEmpty(), "result shown");
		checks.check("limits: anvil allows up to the limit", !anvilResult(anvil, enchanted(level, Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 1),
				enchanted(level, Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 1), null).isEmpty(), "no result");
		checks.check("limits: anvil allows other enchantments", !anvilResult(anvil, new ItemStack(Items.DIAMOND_SWORD),
				enchanted(level, Items.DIAMOND_SWORD, Enchantments.LOOTING, 3), null).isEmpty(), "no result");
		checks.check("limits: a level already over the limit stays", !anvilResult(anvil, enchanted(level, Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5),
				enchanted(level, Items.DIAMOND_SWORD, Enchantments.LOOTING, 1), null).isEmpty(), "no result");
		command(server, "im enchant diamond_sword reset");
		anvilResult(anvil, new ItemStack(Items.DIAMOND_SWORD), sharpnessBook.copy(), null);
		pat.experienceLevel = 30;
		command(server, "im enchant diamond_sword sharpness 2");
		anvil.clicked(2, 0, ContainerInput.PICKUP, pat);
		checks.check("limits: a stale anvil result cannot be taken after a limit tightens", pat.experienceLevel == 30
				&& anvil.getCarried().isEmpty() && anvil.getSlot(1).getItem().is(Items.ENCHANTED_BOOK), "levels " + pat.experienceLevel);
		pat.closeContainer();
		command(server, "im enchant diamond_sword reset");
		command(server, "im enchant diamond_sword false");
	}

	private static ItemStack anvilResult(AnvilMenu anvil, ItemStack target, ItemStack addition, String name) {
		anvil.getSlot(0).set(target);
		anvil.getSlot(1).set(addition);
		if (name != null) anvil.setItemName(name);
		anvil.createResult();
		return anvil.getSlot(2).getItem().copy();
	}

	private static void command(MinecraftServer server, String command) {
		server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
	}

	// --- Performance ----------------------------------------------------------------------------

	/** Times the hooked paths. The script compares runs with no rule against runs with rules. */
	private static void perf(ServerLevel level, BlockPos base, Checks checks) {
		BlockPos at = base.offset(0, 0, 25);
		TestPlayer pat = player(level, "Perf", at);
		for (int slot = 0; slot < 36; slot++) pat.getInventory().setItem(slot, shulkerWith(new ItemStack(Items.DIRT, 64), new ItemStack(Items.DIAMOND, 1)));
		pat.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 16));
		ItemEntity blocked = new ItemEntity(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, new ItemStack(Items.DIAMOND, 8));
		blocked.setNoPickUpDelay();
		level.addFreshEntity(blocked);
		report(checks, "pickup", 20_000, () -> blocked.playerTouch(pat));
		blocked.discard();

		BlockPos chestPos = at.offset(3, 0, 0);
		ChestBlockEntity chest = chest(level, chestPos);
		chest.setItem(0, new ItemStack(Items.DIAMOND, 8));
		AbstractContainerMenu menu = pat.use(level, chestPos);
		report(checks, "click", 20_000, () -> menu.clicked(0, 0, ContainerInput.QUICK_MOVE, pat));
		pat.closeContainer();

		BlockPos ore = at.offset(-3, 0, 0);
		var params = new net.minecraft.world.level.storage.loot.LootParams.Builder(level)
				.withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN, net.minecraft.world.phys.Vec3.atCenterOf(ore))
				.withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL, new ItemStack(Items.IRON_PICKAXE));
		int[] generated = new int[1];
		report(checks, "blockloot", 20_000, () -> Blocks.DIAMOND_ORE.defaultBlockState().getDrops(params)
				.forEach(stack -> generated[0] += stack.getCount()));
		checks.lines.add("SKTEST PERF generated_items=" + generated[0]);

		EnchantmentMenu table = new EnchantmentMenu(1, pat.getInventory(), ContainerLevelAccess.create(level, at));
		pat.containerMenu = table;
		table.getSlot(1).set(new ItemStack(Items.LAPIS_LAZULI, 3));
		ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
		report(checks, "table", 5_000, () -> table.getSlot(0).set(sword.copy()));
		AnvilMenu anvil = new AnvilMenu(2, pat.getInventory(), ContainerLevelAccess.create(level, at));
		pat.containerMenu = anvil;
		anvil.getSlot(0).set(sword.copy());
		ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
		book.set(DataComponents.STORED_ENCHANTMENTS, enchanted(level, Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3).get(DataComponents.ENCHANTMENTS));
		anvil.getSlot(1).set(book);
		report(checks, "anvil", 5_000, anvil::createResult);
		pat.closeContainer();
		checks.check("performance probes ran", true, "");
	}

	private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("sk-testkit");
	private static Runnable load;
	private static int loadTicks;
	private static long[] loadNanos;
	private static long lastTick;
	private static MinecraftServer loadServer;

	/**
	 * Runs one pickup, chest transfer and loot workload every tick for 200 ticks, then logs the 50th and
	 * 95th percentile of the measured tick intervals. The script compares servers with and without rules.
	 */
	private static void startLoad(MinecraftServer server, ServerLevel level, BlockPos base, Checks checks) {
		BlockPos at = base.offset(0, 0, 30);
		TestPlayer pat = player(level, "Load", at);
		for (int slot = 1; slot < 36; slot++) pat.getInventory().setItem(slot, shulkerWith(new ItemStack(Items.DIRT, 64), new ItemStack(Items.DIAMOND, 1)));
		pat.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 16));
		ItemEntity blocked = new ItemEntity(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, new ItemStack(Items.DIAMOND, 8));
		blocked.setNoPickUpDelay();
		level.addFreshEntity(blocked);
		BlockPos chestPos = at.offset(3, 0, 0);
		ChestBlockEntity chest = chest(level, chestPos);
		chest.setItem(0, new ItemStack(Items.DIAMOND, 8));
		AbstractContainerMenu menu = pat.use(level, chestPos);
		var params = new net.minecraft.world.level.storage.loot.LootParams.Builder(level)
				.withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN, net.minecraft.world.phys.Vec3.atCenterOf(at))
				.withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL, new ItemStack(Items.IRON_PICKAXE));
		loadNanos = new long[200];
		loadTicks = 0;
		lastTick = 0;
		loadServer = server;
		load = () -> {
			for (int i = 0; i < 200; i++) blocked.playerTouch(pat);
			for (int i = 0; i < 50; i++) {
				menu.clicked(0, 0, ContainerInput.QUICK_MOVE, pat);
				menu.clicked(27, 0, ContainerInput.QUICK_MOVE, pat);
			}
			for (int i = 0; i < 200; i++) Blocks.DIAMOND_ORE.defaultBlockState().getDrops(params);
		};
		checks.check("load started", true, "");
	}

	/** Called at the end of every server tick by the test kit. */
	static void tick() {
		if (load == null) return;
		long now = System.nanoTime();
		long started = now;
		load.run();
		long work = System.nanoTime() - started;
		if (lastTick != 0) loadNanos[loadTicks++] = work;
		lastTick = now;
		if (loadTicks == loadNanos.length) {
			long[] sorted = loadNanos.clone();
			Arrays.sort(sorted);
			long[] ticks = loadServer.getTickTimesNanos().clone();
			Arrays.sort(ticks);
			LOGGER.info("SKTEST PERF load work_p50_us={} work_p95_us={} tick_p95_us={}", sorted[sorted.length / 2] / 1000,
					sorted[sorted.length * 95 / 100] / 1000, ticks[ticks.length * 95 / 100] / 1000);
			LOGGER.info("SKTEST LOADDONE");
			load = null;
		}
	}

	private static void report(Checks checks, String name, int iterations, Runnable work) {
		for (int i = 0; i < iterations / 10; i++) work.run();
		long start = System.nanoTime();
		for (int i = 0; i < iterations; i++) work.run();
		long elapsed = System.nanoTime() - start;
		checks.lines.add("SKTEST PERF " + name + " ns_per_op=" + elapsed / iterations);
	}

}
