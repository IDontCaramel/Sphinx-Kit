package net.caramel.sk.modules.lockout;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.caramel.sk.MinecraftBootstrap;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LockoutStorageTest {
	@BeforeAll
	static void bootstrap() {
		MinecraftBootstrap.run();
	}

	@Test
	void independentLocksAndBypassesSurviveWorldSave() {
		LockoutStorage storage = new LockoutStorage();
		UUID player = UUID.randomUUID();
		assertFalse(storage.isLocked(Level.NETHER));
		assertTrue(storage.setLocked(Level.NETHER, true));
		assertTrue(storage.setLocked(Level.END, true));
		assertTrue(storage.setWhitelisted(player, true));
		assertTrue(storage.isDirty());
		storage.setDirty(false);
		assertFalse(storage.setLocked(Level.NETHER, true));
		assertFalse(storage.setWhitelisted(player, true));
		assertFalse(storage.isDirty());

		Tag saved = LockoutStorage.CODEC.encodeStart(NbtOps.INSTANCE, storage).getOrThrow();
		LockoutStorage loaded = LockoutStorage.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();
		assertTrue(loaded.isLocked(Level.NETHER));
		assertFalse(loaded.isLocked(Level.OVERWORLD));
		assertTrue(loaded.bypasses(player));
		assertFalse(loaded.bypasses(UUID.randomUUID()));
		assertTrue(loaded.setWhitelisted(player, false));
		assertFalse(loaded.bypasses(player));
		assertTrue(loaded.setLocked(Level.NETHER, false));
		assertFalse(loaded.isLocked(Level.NETHER));
		assertTrue(loaded.isLocked(Level.END));
		assertTrue(loaded.isDirty());
	}

	@Test
	void corruptWhitelistCannotLoadPartially() {
		var invalid = JsonParser.parseString("""
				{"locked":["minecraft:the_end"],"whitelist":["00000000-0000-0000-0000-000000000001","broken"]}
				""");
		assertTrue(LockoutStorage.CODEC.parse(JsonOps.INSTANCE, invalid).resultOrPartial().isEmpty());
	}
}
