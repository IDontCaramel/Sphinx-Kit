package net.caramel.sk.modules.soulbook;

import net.caramel.sk.modules.soulbook.mixin.ItemEntityAccessor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * A soulbook lying in the world. Fire consumes it immediately. In water it lasts until the cursed signer dies.
 * Once it has settled on the ground it follows its owner instead, or blinks until it despawns while it cannot.
 */
public final class SoulbookDrop {
	public interface Carrier {
		boolean sk$isDrowningBook();
	}

	private static final int SETTLE_TICKS = 20;
	private static final double CHASE_SPEED = 0.1;
	private static final double CLIMB_SPEED = 0.2;
	/** Just under 1.5, so the book crosses full blocks but not fences and walls. */
	private static final double MAX_CLIMB = 1.49;
	private static final double LOOK_AHEAD = 0.3;
	/** Moving less than this per tick against an obstacle counts as stuck rather than sliding along it. */
	private static final double STUCK_SPEED = 0.02;
	private static final double ARRIVED = 0.5;
	private static final int FIRST_DETOUR_TICKS = 20;
	private static final int LONGEST_DETOUR_TICKS = 640;
	private static final int BLINK_TICKS = 10;
	private static final double POP_UP = 0.35;
	private static final double POP_SIDEWAYS = 0.2;
	/** Half the ticket's lifetime, so it never runs out while the book ticks. */
	private static final int TICKET_REFRESH_TICKS = 20;
	/** The smallest radius at which the book's own chunk ticks entities. Thrown ender pearls use it too. */
	private static final int TICKET_RADIUS = 2;
	/** Every client has this model, and it draws nothing. */
	private static final Identifier NO_MODEL = Identifier.withDefaultNamespace("air");

	private final ItemEntity book;
	/** True once the book came to rest on dry ground. From then on water is something it crosses, not a drowning. */
	private boolean settled;
	private int groundTicks;
	private boolean drowning;
	private boolean hidden;
	private ItemStack hiddenStack;
	private UUID cachedSigner;
	private ChunkPos heldChunk;
	/** Height the book last stood or floated at, from which climbs are measured. */
	private double footing;
	private int detourTicks;
	private int detourLength;
	private boolean detourLeft;
	private double detourStartDistance;

	public SoulbookDrop(ItemEntity book, boolean settled, boolean drowning) {
		this.book = book;
		this.settled = settled;
		this.drowning = drowning;
		this.footing = book.getY();
	}

	public boolean isSettled() {
		return settled;
	}

	public boolean isDrowning() {
		return drowning;
	}

	public void tick(ServerLevel level) {
		if (drowning) {
			// A logout pauses the curse. Only death lifts it.
			UUID signer = cachedSigner;
			if (signer == null) {
				signer = Soulbooks.recordedOwner(book.getItem()).orElseThrow();
				cachedSigner = signer;
			}
			if (SoulCurses.get(level.getServer()).isCursed(signer)) keepFloating();
			else book.discard();
			return;
		}
		boolean inWater = book.isInWater();
		if (!settled) {
			groundTicks = book.onGround() && !inWater ? groundTicks + 1 : 0;
			if (groundTicks < SETTLE_TICKS) return;
			settled = true;
		}
		ServerPlayer owner = owner(level.getServer());
		boolean reachable = owner != null && owner.level() == level;
		if (reachable) chase(owner);
		blink(level, !reachable && !inWater);
	}

	/** Vanilla updates water contact during the item tick. Check it before the next tick starts. */
	public void afterTick(ServerLevel level) {
		if (!settled && !drowning && book.isInWater()) {
			MinecraftServer server = level.getServer();
			if (SoulCurses.get(server).start(owner(server), SoulCurse.Kind.DROWN, throwerName(server))) {
				drowning = true;
				keepFloating();
			}
		}
		holdChunk(level);
	}

	/**
	 * Keeps the book's chunk ticking, or a book nobody is near would neither travel nor expire. Must run after the
	 * book moved: the ticket covers one chunk, and in the next one the book would not tick again to renew it.
	 */
	private void holdChunk(ServerLevel level) {
		ChunkPos chunk = book.chunkPosition();
		if (chunk.equals(heldChunk) && book.tickCount % TICKET_REFRESH_TICKS != 0) return;
		heldChunk = chunk;
		level.getChunkSource().addTicketWithRadius(TicketType.ENDER_PEARL, chunk, TICKET_RADIUS);
	}

	private ServerPlayer owner(MinecraftServer server) {
		return Soulbooks.availableOwner(server.getPlayerList(), book.getItem());
	}

	private void keepFloating() {
		book.setPickUpDelay(2);
		accessor().sk$setAge(0);
	}

	/** Handles fire or lava about to damage the book. Returns whether that used the book up. */
	public boolean burn(ServerLevel level) {
		MinecraftServer server = level.getServer();
		if (SoulCurses.get(server).start(owner(server), SoulCurse.Kind.BURN, throwerName(server))) {
			book.discard();
			return true;
		}
		popOut();
		return false;
	}

	private void popOut() {
		Entity thrower = book.getOwner();
		Vec3 away = thrower == null ? Vec3.ZERO : horizontal(thrower.position().subtract(book.position())).normalize();
		if (away.equals(Vec3.ZERO)) away = Vec3.directionFromRotation(0, book.getRandom().nextFloat() * 360);
		book.clearFire();
		book.setDeltaMovement(away.x * POP_SIDEWAYS, POP_UP, away.z * POP_SIDEWAYS);
		book.needsSync = true;
	}

	private void chase(ServerPlayer owner) {
		// Counts as fresh, so the book does not despawn on a long way.
		if (book.getAge() > 0) accessor().sk$setAge(0);
		Vec3 toOwner = horizontal(owner.position().subtract(book.position()));
		double distance = toOwner.length();
		Vec3 step = distance < ARRIVED ? Vec3.ZERO : toOwner.scale(CHASE_SPEED / distance);
		footing = book.onGround() || book.isInWater() ? book.getY() : Math.min(footing, book.getY());
		if (detourTicks > 0 && isClear(step, 0)) detourTicks = 0;
		if (detourTicks == 0 && isStuck(step)) startDetour(distance);
		if (detourTicks > 0) {
			detourTicks--;
			// Still pushes forward, or the book drifts off the obstacle and takes that for a clear way.
			step = step.add(detourLeft ? new Vec3(step.z, 0, -step.x) : new Vec3(-step.z, 0, step.x));
		}
		double vertical = book.horizontalCollision && canClimb(step) ? CLIMB_SPEED : book.getDeltaMovement().y;
		book.setDeltaMovement(step.x, vertical, step.z);
		// Item entities otherwise update clients once a second, which looks jerky.
		if (book.tickCount % 3 == 0) book.needsSync = true;
	}

	private boolean isStuck(Vec3 step) {
		if (!book.horizontalCollision || step.equals(Vec3.ZERO)) return false;
		boolean underOverhang = book.verticalCollision && !book.verticalCollisionBelow;
		double moved = Math.hypot(book.getX() - book.xo, book.getZ() - book.zo);
		return moved < STUCK_SPEED && (underOverhang || !canClimb(step));
	}

	private boolean canClimb(Vec3 step) {
		return !step.equals(Vec3.ZERO) && isClear(step, footing + MAX_CLIMB - book.getY());
	}

	/** Whether the book would fit a little further along {@code step}, raised by {@code height}. */
	private boolean isClear(Vec3 step, double height) {
		Vec3 ahead = step.normalize().scale(LOOK_AHEAD);
		return book.level().noCollision(book, book.getBoundingBox().move(ahead.x, height, ahead.z).deflate(1.0E-7));
	}

	/**
	 * Goes sideways until the way to the owner is clear, for a limited time. Takes turns left and right and goes
	 * further each time the same obstacle stops the book.
	 */
	private void startDetour(double distance) {
		boolean sameObstacle = detourLength > 0 && Math.abs(distance - detourStartDistance) < 3;
		detourLength = sameObstacle ? Math.min(detourLength * 2, LONGEST_DETOUR_TICKS) : FIRST_DETOUR_TICKS;
		detourTicks = detourLength;
		detourLeft = !detourLeft;
		detourStartDistance = distance;
	}

	/** Shows the book again once it no longer works, or it could stay invisible halfway through a blink. */
	public void stop(ServerLevel level) {
		blink(level, false);
	}

	/** Only clients near the book are told it looks different. The item itself never changes. */
	private void blink(ServerLevel level, boolean waiting) {
		boolean hide = waiting && book.tickCount / BLINK_TICKS % 2 == 1;
		if (hide == hidden) return;
		hidden = hide;
		ItemStack shown;
		if (hide) {
			if (hiddenStack == null) {
				hiddenStack = book.getItem().copy();
				hiddenStack.set(DataComponents.ITEM_MODEL, NO_MODEL);
			}
			shown = hiddenStack;
		} else {
			shown = book.getItem();
		}
		level.getChunkSource().sendToTrackingPlayers(book, new ClientboundSetEntityDataPacket(book.getId(),
				List.of(SynchedEntityData.DataValue.create(ItemEntityAccessor.sk$itemData(), shown))));
	}

	private Optional<String> throwerName(MinecraftServer server) {
		if (accessor().sk$getThrower() == null) return Optional.empty();
		UUID thrower = accessor().sk$getThrower().getUUID();
		ServerPlayer online = server.getPlayerList().getPlayer(thrower);
		return online != null ? Optional.of(online.getPlainTextName()) : server.services().nameToIdCache().get(thrower).map(NameAndId::name);
	}

	private ItemEntityAccessor accessor() {
		return (ItemEntityAccessor) book;
	}

	private static Vec3 horizontal(Vec3 vector) {
		return new Vec3(vector.x, 0, vector.z);
	}
}
