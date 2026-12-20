package net.caramel.sk.modules.lockout;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LockoutLogTest {
	@Test
	void latestTenAreNewestFirstAndHistorySurvivesRestart(@TempDir Path directory) throws IOException {
		try (LockoutLog log = new LockoutLog(directory)) {
			assertTrue(log.latest().join().isEmpty());
			for (int i = 0; i < 150; i++) log.record("Player" + i, "minecraft:the_nether");
		}
		try (LockoutLog log = new LockoutLog(directory)) {
			log.record("Alex", "minecraft:the_end");
			var latest = log.latest().join();
			assertEquals(10, latest.size());
			assertTrue(latest.getFirst().endsWith(" Alex -> minecraft:the_end"));
			Instant.parse(latest.getFirst().split(" ")[0]);
			for (int i = 1; i < 10; i++) {
				assertTrue(latest.get(i).endsWith(" Player" + (150 - i) + " -> minecraft:the_nether"));
			}
		}
		assertEquals(151, Files.readAllLines(directory.resolve("lockout_logs")).size());
	}
}
