package net.caramel.sk.testkit;

import net.caramel.sk.modules.soulbook.SoulCurses;
import net.caramel.sk.modules.soulbook.SoulbookClaims;
import net.caramel.sk.modules.soulbook.Soulbooks;
import net.caramel.sk.testkit.SkTestKit.Checks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.util.Prediction;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.dolphin.Dolphin;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.WrittenBookContent;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Soulbook checks that take many ticks. The smoke script connects two real clients: Soul, who signed the book,
 * and Thrower, who carries a copy in the first hotbar slot and throws it.
 */
final class SoulbookScenarios {
	private static final int FLOOR = 199;
	private static final int HALF_WIDTH = 8;
	private static final int LENGTH = 80;

	/** Looks at the world once per tick and returns true when the scenario is over. */
	private interface Watch {
		boolean tick(int ticks);
	}

	private static Watch watch;
	private static int ticks;
	private static Runnable finished;

	private final MinecraftServer server;
	private final ServerLevel level;
	private final Checks checks;
	/** The near end of the arena, at floor level. The arena stretches from here towards positive X. */
	private final BlockPos base;

	private SoulbookScenarios(MinecraftServer server, Checks checks) {
		this.server = server;
		this.level = server.overworld();
		this.checks = checks;
		this.base = level.getRespawnData().pos().offset(-60, 0, 0).atY(FLOOR);
	}

	static void start(String scenario, MinecraftServer server, Checks checks, Runnable whenFinished) {
		SoulbookScenarios run = new SoulbookScenarios(server, checks);
		ticks = 0;
		finished = whenFinished;
		watch = switch (scenario) {
			case "sb-arena" -> run.arena();
			case "sb-home" -> run.home();
			case "sb-fire" -> run.fire();
			case "sb-burning" -> run.untilDeath(true);
			case "sb-drowning" -> run.untilDeath(false);
			case "sb-protected-burning" -> run.protection(new BlockPos(4, 1, 5), MobEffects.WATER_BREATHING, MobEffects.FIRE_RESISTANCE);
			case "sb-protected-drowning" -> run.protection(new BlockPos(19, 0, 5), MobEffects.FIRE_RESISTANCE, MobEffects.WATER_BREATHING);
			case "sb-fire-offline" -> run.popsOut(new BlockPos(4, 1, 5), "fire");
			case "sb-lava-offline" -> run.popsOut(new BlockPos(12, 0, 5), "lava");
			case "sb-water" -> run.water();
			case "sb-water-offline" -> run.waterOffline();
			case "sb-chase" -> run.chase();
			case "sb-tall-wall" -> run.tallWall();
			case "sb-terrain" -> run.terrain();
			case "sb-limit" -> run.limit();
			case "sb-disabled" -> run.disabled();
			default -> elapsed -> {
				checks.fail("scenario", "unknown scenario " + scenario);
				return true;
			};
		};
	}

	/** Called at the end of every server tick by the test kit. */
	static void tick() {
		if (watch != null && watch.tick(ticks++)) {
			watch = null;
			finished.run();
		}
	}

	// --- Helpers --------------------------------------------------------------------------------

	private ServerPlayer soul() {
		return server.getPlayerList().getPlayerByName("Soul");
	}

	private ServerPlayer thrower() {
		return server.getPlayerList().getPlayerByName("Thrower");
	}

	private boolean cursed(ServerPlayer player) {
		return SoulCurses.get(server).isCursed(player.getUUID());
	}

	/** A copy of Thrower's soulbook without its id, so it can take its signer's place again. */
	private ItemStack soulbook() {
		ItemStack book = thrower().getInventory().getItem(0).copy();
		CustomData.update(DataComponents.CUSTOM_DATA, book, root -> root.remove("sphinx-kit:soulbook_id"));
		return book;
	}

	/** The thrown book has its own id, so it does not stack with the one in the first slot. */
	private boolean throwerCaughtBook() {
		Inventory inventory = thrower().getInventory();
		return IntStream.range(1, inventory.getContainerSize()).anyMatch(slot -> Soulbooks.isBound(inventory.getItem(slot)));
	}

	private static void moveTo(ServerPlayer player, Vec3 to) {
		player.teleportTo(to.x, to.y, to.z);
	}

	/** Has Thrower throw a copy of the soulbook as its signer's only one, then places it exactly, so the throw's random spread does not matter. */
	private ItemEntity throwAt(Vec3 at) {
		ItemStack stack = soulbook();
		Soulbooks.signer(server, stack).ifPresent(SoulbookClaims.get(server)::release);
		ItemEntity book = thrower().drop(stack, true, Prediction.SERVER_ONLY);
		book.setPos(at);
		book.setDeltaMovement(Vec3.ZERO);
		return book;
	}

	private void fill(int x1, int y1, int z1, int x2, int y2, int z2, Block block) {
		for (BlockPos pos : BlockPos.betweenClosed(base.offset(x1, y1, z1), base.offset(x2, y2, z2))) {
			level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS);
		}
	}

	// --- Setup ----------------------------------------------------------------------------------

	/**
	 * A floating walled strip. Near the start, at positive Z, lie a fire, a lava pool and a water pool. Further
	 * on stand a 1-high wall, a 3-high wall with a way around it, a tree on the direct line and a river.
	 */
	private Watch arena() {
		fill(0, -3, -HALF_WIDTH - 1, LENGTH, 0, HALF_WIDTH + 1, Blocks.STONE);
		fill(0, 1, -HALF_WIDTH - 1, LENGTH, 12, HALF_WIDTH + 1, Blocks.AIR);
		fill(4, 0, 5, 4, 0, 5, Blocks.NETHERRACK);
		fill(4, 1, 5, 4, 1, 5, Blocks.FIRE);
		fill(11, 0, 4, 13, 0, 6, Blocks.LAVA);
		// Light keeps the water from freezing at this height. Ice would push a floating book out.
		fill(18, -2, 4, 20, -2, 6, Blocks.GLOWSTONE);
		fill(52, -2, -HALF_WIDTH, 57, -2, HALF_WIDTH, Blocks.GLOWSTONE);
		fill(18, -1, 4, 20, 0, 6, Blocks.WATER);
		fill(26, 1, -HALF_WIDTH - 1, 26, 1, HALF_WIDTH + 1, Blocks.STONE);
		fill(32, 1, -HALF_WIDTH - 1, 32, 3, 3, Blocks.STONE);
		fill(40, 3, -2, 44, 4, 2, Blocks.GLASS);
		fill(42, 1, 0, 42, 4, 0, Blocks.OAK_LOG);
		fill(52, -1, -HALF_WIDTH, 57, 0, HALF_WIDTH, Blocks.WATER);
		return home();
	}

	private Watch home() {
		Vec3 home = Vec3.atBottomCenterOf(base.offset(8, 1, -4));
		moveTo(thrower(), home);
		if (soul() != null) moveTo(soul(), home.add(2, 0, 0));
		return elapsed -> {
			boolean ready = level.isPositionEntityTicking(base.offset(8, 1, 0)) && (soul() == null || soul().connection.hasClientLoaded());
			if (!ready && elapsed < 400) return false;
			checks.check("the players are in the arena", ready, "chunks or client not ready");
			return true;
		};
	}

	// --- Fire and lava --------------------------------------------------------------------------

	private Watch fire() {
		Vec3 fire = Vec3.atBottomCenterOf(base.offset(4, 1, 5));
		ItemEntity book = throwAt(fire);
		ItemEntity[] second = new ItemEntity[1];
		return elapsed -> {
			if (elapsed == 20) {
				checks.check("fire uses up the book", book.isRemoved(), "book at " + book.position());
				checks.check("the signer is cursed, not the thrower", cursed(soul()) && !cursed(thrower()), "cursed " + cursed(soul()));
				second[0] = throwAt(fire);
			}
			if (elapsed < 60) return false;
			checks.check("a second book is not wasted while the curse runs", second[0].isAlive(), "gone");
			second[0].discard();
			return true;
		};
	}

	/** Follows a curse until it kills. The caller checks the death message in the log and the air its client was sent. */
	private Watch untilDeath(boolean burning) {
		ServerPlayer victim = soul();
		ItemEntity floating = burning ? null : level.getEntitiesOfClass(ItemEntity.class,
				new AABB(base.offset(19, 0, 5)).inflate(3), item -> Soulbooks.isBound(item.getItem())).stream().findFirst().orElse(null);
		if (!burning) checks.check("the drowning book survives a restart", floating != null, "missing");
		float[] health = {victim.getHealth()};
		List<String> problems = new ArrayList<>();
		return elapsed -> {
			if (victim.getHealth() > health[0]) problems.add("healed from " + health[0] + " to " + victim.getHealth());
			health[0] = victim.getHealth();
			if (victim.isAlive()) {
				if (floating != null && (!floating.isAlive() || !floating.hasPickUpDelay())) problems.add("book gone or collectible at tick " + elapsed);
				if (!cursed(victim)) problems.add("curse ended early at tick " + elapsed);
				if (burning && !victim.isOnFire()) problems.add("no flames at tick " + elapsed);
				if (elapsed < 900) return false;
			}
			if (floating != null) {
				if (floating.isAlive() && elapsed < 900) return false;
				checks.check("death consumes the floating book", floating.isRemoved() && !SoulbookClaims.get(server).hasBook(victim.getUUID()), "book or claim remains");
			}
			checks.check((burning ? "burning" : "drowning") + " goes on until death without healing", victim.isDeadOrDying() && problems.isEmpty(),
					"health " + victim.getHealth() + ", " + problems.stream().limit(5).toList());
			checks.check("the curse ends with the death", !cursed(victim), "still cursed");
			checks.lines.add("SKTEST INFO died after " + elapsed + " ticks");
			return true;
		};
	}

	/** The matching effect holds the curse off only while it lasts. Leaves Soul dead. */
	private Watch protection(BlockPos hazard, Holder<MobEffect> wrong, Holder<MobEffect> right) {
		ServerPlayer signer = soul();
		boolean burning = right == MobEffects.FIRE_RESISTANCE;
		throwAt(Vec3.atBottomCenterOf(base.offset(hazard)));
		// Drowning first hurts once the air has run out, by which time burning would have killed.
		int drinkAt = burning ? 100 : 400;
		float[] protectedHealth = new float[1];
		return elapsed -> {
			if (elapsed == 20) signer.addEffect(new MobEffectInstance(wrong, 1200));
			if (elapsed == drinkAt) {
				checks.check("the other potion does not protect", cursed(signer) && signer.getHealth() < signer.getMaxHealth(), "health " + signer.getHealth());
				protectedHealth[0] = signer.getHealth();
				signer.addEffect(new MobEffectInstance(right, 200));
			}
			if (elapsed == drinkAt + 190) {
				checks.check("the matching potion stops the damage", signer.isAlive() && signer.getHealth() == protectedHealth[0] && !signer.isOnFire(),
						"health " + signer.getHealth() + " of " + protectedHealth[0]);
				checks.check("the curse outlasts the potion", cursed(signer), "lifted");
				if (!burning) checks.check("air refills under the potion", signer.getAirSupply() == signer.getMaxAirSupply(), "air " + signer.getAirSupply());
			}
			if (elapsed < drinkAt + 200 || signer.isAlive() && elapsed < 1300) return false;
			checks.check("the curse kills once the potion runs out", signer.isDeadOrDying() && !cursed(signer), "health " + signer.getHealth());
			return true;
		};
	}

	/** The offline signer's book leaves the fire or lava, settles, stays put and despawns as usual. */
	private Watch popsOut(BlockPos from, String hazard) {
		ItemEntity book = throwAt(Vec3.atBottomCenterOf(base.offset(from)));
		// Without a tick the book has not taken its signer's place and recorded its id yet.
		Soulbooks.isWorking(server, book);
		ItemStack before = book.getItem().copy();
		Vec3[] rest = new Vec3[1];
		int[] restedAt = new int[1];
		double[] highest = {book.getY()};
		return elapsed -> {
			if (rest[0] == null) {
				highest[0] = Math.max(highest[0], book.getY());
				boolean out = !book.isInLava() && !level.getBlockState(book.blockPosition()).is(Blocks.FIRE);
				boolean still = book.onGround() && book.getDeltaMovement().horizontalDistance() < 0.001;
				if (book.isAlive() && !(out && still) && elapsed < 600) return false;
				checks.check("the book pops out of the " + hazard + " unharmed", book.isAlive() && out && highest[0] > FLOOR + 1.5
						&& ItemStack.matches(before, book.getItem()), "alive " + book.isAlive() + ", highest " + highest[0] + ", at " + book.position());
				rest[0] = book.position();
				restedAt[0] = elapsed;
			}
			if (elapsed < restedAt[0] + 100) return false;
			if (elapsed == restedAt[0] + 100) {
				checks.check("the book stays in place while its owner is offline", book.isAlive() && book.position().distanceTo(rest[0]) < 0.01,
						"moved from " + rest[0] + " to " + book.position());
				checks.check("the blinking book still holds the real item", ItemStack.matches(before, book.getItem()), "item " + book.getItem());
				checks.check("the book ages while it waits", book.getAge() > 100, "age " + book.getAge());
				book.setExtendedLifetime();
				for (int i = 0; i < 11_995; i++) book.tick();
				return false;
			}
			if (!book.isRemoved() && elapsed < restedAt[0] + 120) return false;
			checks.check("the book despawns at the usual age", book.isRemoved(), "age " + book.getAge());
			return true;
		};
	}

	// --- Water ----------------------------------------------------------------------------------

	private Watch water() {
		ItemEntity book = throwAt(Vec3.atCenterOf(base.offset(19, 0, 5)));
		return elapsed -> {
			if (!book.isInWater() && elapsed < 20) return false;
			checks.check("drowning starts on the signer on the first wet tick", book.isInWater() && cursed(soul()) && !cursed(thrower()), "tick " + elapsed);
			checks.check("the drowning book stays afloat", book.isAlive() && book.hasPickUpDelay(), "gone or collectible");
			checks.check("a hopper cannot take the drowning book", !HopperBlockEntity.addItem(new SimpleContainer(1), book), "collected");
			return true;
		};
	}

	private Watch waterOffline() {
		ItemEntity book = throwAt(Vec3.atCenterOf(base.offset(19, 0, 5)));
		return elapsed -> {
			if (elapsed < 200) return false;
			checks.check("a book in water just floats while its owner is offline", book.isAlive() && book.isInWater(), "at " + book.position());
			book.discard();
			return true;
		};
	}

	// --- Chase ----------------------------------------------------------------------------------

	private Watch chase() {
		return follow(Vec3.atBottomCenterOf(base.offset(2, 1, 0)), Vec3.atBottomCenterOf(base.offset(LENGTH - 2, 1, 0)), 2400, "the arena's walls, tree and river");
	}

	/** Encloses the book in a wall exactly 1.5 blocks high, the lowest one it must not cross. */
	private Watch tallWall() {
		fill(62, 1, -2, 66, 1, 2, Blocks.STONE);
		fill(62, 2, -2, 66, 2, 2, Blocks.STONE_SLAB);
		fill(63, 1, -1, 65, 2, 1, Blocks.AIR);
		moveTo(thrower(), Vec3.atBottomCenterOf(base.offset(60, 1, 6)));
		moveTo(soul(), Vec3.atBottomCenterOf(base.offset(72, 1, 0)));
		Vec3 inside = Vec3.atBottomCenterOf(base.offset(64, 1, 0));
		ItemEntity[] book = new ItemEntity[1];
		double[] furthest = new double[2];
		return elapsed -> {
			if (elapsed == 60) book[0] = throwAt(inside);
			if (elapsed <= 60) return false;
			Vec3 moved = book[0].position().subtract(inside);
			furthest[0] = Math.max(furthest[0], Math.max(Math.abs(moved.x), Math.abs(moved.z)));
			furthest[1] = Math.max(furthest[1], moved.y);
			if (elapsed < 660) return false;
			checks.check("a wall 1.5 blocks high stops the book", book[0].isAlive() && furthest[0] > 1 && furthest[0] < 1.5 && furthest[1] < 0.5,
					"alive " + book[0].isAlive() + ", went " + furthest[0] + " sideways and " + furthest[1] + " up");
			book[0].discard();
			fill(62, 1, -2, 66, 2, 2, Blocks.AIR);
			return true;
		};
	}

	/** Natural ground, with whatever trees, slopes and water the fixed seed put there. */
	private Watch terrain() {
		BlockPos start = level.getRespawnData().pos().offset(0, 0, 30);
		return follow(surface(start), surface(start.offset(70, 0, 70)), 6000, "natural terrain");
	}

	private Vec3 surface(BlockPos at) {
		level.getChunk(at);
		return Vec3.atBottomCenterOf(level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at));
	}

	private Watch follow(Vec3 from, Vec3 to, int timeout, String course) {
		ServerPlayer soul = soul();
		soul.getInventory().clearContent();
		moveTo(thrower(), from);
		moveTo(soul, to);
		ItemEntity[] book = new ItemEntity[1];
		return elapsed -> {
			if (elapsed == 60) {
				book[0] = throwAt(from);
				moveTo(thrower(), to);
			}
			if (elapsed <= 60) return false;
			if (elapsed % 100 == 0) checks.lines.add("SKTEST INFO tick " + elapsed + " at " + book[0].position().subtract(from) + " of " + to.subtract(from));
			boolean delivered = soul.getInventory().contains(Soulbooks::isBound) || throwerCaughtBook();
			if (!delivered && book[0].isAlive() && elapsed < timeout) return false;
			checks.check("the book crosses " + course + " with nobody near and reaches its owner", delivered,
					"alive " + book[0].isAlive() + " at " + book[0].position().subtract(from) + " after " + elapsed + " ticks");
			checks.check("crossing water does not drown the owner", !cursed(soul), "cursed");
			checks.lines.add("SKTEST INFO travelled " + from.distanceTo(to) + " blocks in " + elapsed + " ticks");
			book[0].discard();
			for (int slot = 1; slot < thrower().getInventory().getContainerSize(); slot++) thrower().getInventory().setItem(slot, ItemStack.EMPTY);
			return true;
		};
	}

	// --- One book per signer --------------------------------------------------------------------

	/** Leaves Soul without a soulbook. */
	private Watch limit() {
		SoulbookClaims claims = SoulbookClaims.get(server);
		UUID signer = soul().getUUID();
		claims.release(signer);
		ItemStack diary = new ItemStack(Items.WRITTEN_BOOK);
		diary.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(Filterable.passThrough("Diary"), "Soul", 0, List.of(), true));

		ServerPlayer smith = thrower();
		smith.experienceLevel = 30;
		AnvilMenu anvil = new AnvilMenu(1, smith.getInventory(), ContainerLevelAccess.NULL);
		anvil.getSlot(0).set(diary.copyWithCount(2));
		anvil.setItemName("Soulbook");
		checks.check("a stack of books cannot become soulbooks", anvil.getSlot(2).getItem().isEmpty(), "result shown");
		anvil.getSlot(0).set(diary.copy());
		checks.check("previewing a soulbook claims nothing", !anvil.getSlot(2).getItem().isEmpty() && !claims.hasBook(signer), "claimed");
		anvil.clicked(2, 0, ContainerInput.PICKUP, smith);
		ItemStack book = anvil.getCarried().copy();
		anvil.setCarried(ItemStack.EMPTY);
		checks.check("an anvil makes the author's soulbook", claims.isCurrent(book), "took " + book);
		anvil.getSlot(0).set(diary.copy());
		checks.check("an anvil makes no second soulbook", anvil.getSlot(2).getItem().isEmpty(), "result shown");
		anvil.getSlot(0).set(ItemStack.EMPTY);

		CraftingInput copying = CraftingInput.of(2, 1, List.of(book.copy(), new ItemStack(Items.WRITABLE_BOOK)));
		CraftingInput copyingDiary = CraftingInput.of(2, 1, List.of(diary.copy(), new ItemStack(Items.WRITABLE_BOOK)));
		checks.check("a soulbook cannot be copied, other books can", server.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, copying, level).isEmpty()
				&& server.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, copyingDiary, level).isPresent(), "wrong recipes");

		Vec3 aside = Vec3.atBottomCenterOf(base.offset(4, 1, -6));
		ItemEntity second = drop(soulbook(), Vec3.atBottomCenterOf(base.offset(4, 1, 5)));
		ItemEntity taken = drop(book.copy(), aside);
		Dolphin dolphin = EntityTypes.DOLPHIN.create(level, EntitySpawnReason.COMMAND);
		dolphin.take(taken, 1);
		taken.discard();
		checks.check("a book taken by a mob still counts", claims.isCurrent(book), "released");
		ItemEntity[] real = new ItemEntity[1];
		return elapsed -> {
			if (elapsed < 40) return false;
			if (elapsed == 40) {
				checks.check("a second soulbook is powerless", second.isRemoved() && !cursed(soul()) && claims.isCurrent(book), "cursed " + cursed(soul()));
				real[0] = drop(book.copy(), aside);
				return false;
			}
			if (elapsed == 45) {
				checks.check("a book on the ground still counts", real[0].isAlive() && claims.isCurrent(book), "released");
				real[0].hurtServer(level, level.damageSources().cactus(), 100);
				checks.check("a destroyed book makes room for a new one", real[0].isRemoved() && !claims.hasBook(signer), "still claimed");
				return true;
			}
			return false;
		};
	}

	private ItemEntity drop(ItemStack stack, Vec3 at) {
		ItemEntity entity = new ItemEntity(level, at.x, at.y, at.z, stack, 0, 0, 0);
		entity.setNeverPickUp();
		level.addFreshEntity(entity);
		return entity;
	}

	// --- Switched off ---------------------------------------------------------------------------

	private Watch disabled() {
		ItemEntity ground = throwAt(Vec3.atBottomCenterOf(base.offset(4, 1, -6)));
		ItemEntity burnt = throwAt(Vec3.atBottomCenterOf(base.offset(4, 1, 5)));
		return elapsed -> {
			if (elapsed < 100) return false;
			checks.check("a soulbook burns like any book", burnt.isRemoved(), "at " + burnt.position());
			checks.check("a soulbook on the ground stays put", ground.isAlive() && ground.position().distanceTo(Vec3.atBottomCenterOf(base.offset(4, 1, -6))) < 0.5,
					"at " + ground.position());
			checks.check("nobody burns", !soul().isOnFire() && soul().getHealth() == soul().getMaxHealth(), "health " + soul().getHealth());
			ground.discard();
			return true;
		};
	}
}
