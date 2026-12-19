package net.caramel.sk.modules.soulbook;

import net.caramel.sk.MinecraftBootstrap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SoulCursesTest {
	private static final UUID BURNING = UUID.fromString("11111111-2222-3333-4444-555555555555");
	private static final UUID DROWNING = UUID.fromString("66666666-7777-8888-9999-000000000000");

	@BeforeAll
	static void bootstrap() {
		MinecraftBootstrap.run();
	}

	@Test
	void cursesSurviveSavingAndLoading() {
		SoulCurses curses = new SoulCurses(Map.of(
				BURNING, new SoulCurse(SoulCurse.Kind.BURN, Optional.empty(), 0),
				DROWNING, new SoulCurse(SoulCurse.Kind.DROWN, Optional.of("Thrower"), 137)));
		Tag saved = SoulCurses.CODEC.encodeStart(NbtOps.INSTANCE, curses).getOrThrow();
		SoulCurses loaded = SoulCurses.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		assertEquals(2, loaded.size());
		assertTrue(loaded.isCursed(BURNING) && loaded.isCursed(DROWNING));
		assertEquals(saved, SoulCurses.CODEC.encodeStart(NbtOps.INSTANCE, loaded).getOrThrow());
		CompoundTag drowning = ((CompoundTag) saved).getCompoundOrEmpty(DROWNING.toString());
		assertEquals("Thrower", drowning.getStringOr("thrower", ""));
		assertEquals(137, drowning.getIntOr("air", 0));
	}

	@Test
	void aLiftedCurseIsGone() {
		SoulCurses curses = new SoulCurses(Map.of(BURNING, new SoulCurse(SoulCurse.Kind.BURN, Optional.empty(), 0)));
		curses.lift(BURNING);
		assertFalse(curses.isCursed(BURNING));
	}
}
