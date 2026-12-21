package net.caramel.sk.modules.soulbook;

import net.caramel.sk.MinecraftBootstrap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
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
	void deathMessagesAreTranslatableForDiscordMcChat() {
		assertDeathMessage(SoulCurse.Kind.BURN, Optional.empty(), "Soul's soul was burnt");
		assertDeathMessage(SoulCurse.Kind.BURN, Optional.of("Thrower"), "Soul's soul was burnt by Thrower");
		assertDeathMessage(SoulCurse.Kind.DROWN, Optional.empty(), "Soul's soul was drowned");
		assertDeathMessage(SoulCurse.Kind.DROWN, Optional.of("Thrower"), "Soul's soul was drowned by Thrower");
	}

	private static void assertDeathMessage(SoulCurse.Kind kind, Optional<String> thrower, String expected) {
		Component message = SoulDamageSource.deathMessage(Component.literal("Soul"), new SoulCurse(kind, thrower, 0));
		TranslatableContents contents = assertInstanceOf(TranslatableContents.class, message.getContents());
		assertEquals(expected, message.getString());
		assertEquals(expected, Component.translatable(contents.getKey(), contents.getArgs()).getString());
	}

	@Test
	void aLiftedCurseIsGone() {
		SoulCurses curses = new SoulCurses(Map.of(BURNING, new SoulCurse(SoulCurse.Kind.BURN, Optional.empty(), 0)));
		curses.lift(BURNING);
		assertFalse(curses.isCursed(BURNING));
	}
}
