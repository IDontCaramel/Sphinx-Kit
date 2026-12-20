package net.caramel.sk.modules.lockout;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Serialize reads and appends off the tick thread, so /lockout logs includes every preceding denial. */
final class LockoutLog implements AutoCloseable {
	private static final Logger LOGGER = LoggerFactory.getLogger("sphinx-kit/lockout");
	private static final int LIMIT = 10;
	private final ExecutorService io = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("lockout-log").factory());
	private final Path file;

	LockoutLog(Path directory) {
		file = directory.resolve("lockout_logs");
	}

	void record(String player, String destination) {
		String line = Instant.now().truncatedTo(ChronoUnit.SECONDS) + " " + player + " -> " + destination;
		io.execute(() -> {
			try {
				Files.createDirectories(file.getParent());
				Files.writeString(file, line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			} catch (IOException e) {
				LOGGER.error("Cannot append to {}: {}", file, line, e);
			}
		});
	}

	CompletableFuture<List<String>> latest() {
		return CompletableFuture.supplyAsync(() -> {
			if (Files.notExists(file)) return List.of();
			try (var channel = Files.newByteChannel(file)) {
				// Each line contains a UTC timestamp, a Minecraft name and a vanilla dimension ID.
				// Even with a partial first line, the final 4 KiB easily holds ten complete entries.
				channel.position(Math.max(0, channel.size() - 4096));
				String tail = new String(Channels.newInputStream(channel).readAllBytes(), StandardCharsets.UTF_8);
				return tail.lines().toList().reversed().stream().limit(LIMIT).toList();
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}, io);
	}

	@Override
	public void close() {
		io.close();
	}
}
