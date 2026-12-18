package net.caramel.sk.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Every read and write of a settings file goes through here. Start the server with
 * {@code -Dsphinx-kit.trace-settings-io=true} to log each access with its thread, so tests can count them.
 */
public class SettingsFiles {
	public static final SettingsFiles DEFAULT = new SettingsFiles();
	private static final Logger LOGGER = LoggerFactory.getLogger("sphinx-kit/settings-io");
	private static final boolean TRACE = Boolean.getBoolean("sphinx-kit.trace-settings-io");

	public boolean exists(Path file) {
		return Files.exists(file);
	}

	public String read(Path file) throws IOException {
		trace("read", file);
		return Files.readString(file, StandardCharsets.UTF_8);
	}

	public void write(Path file, String text) throws IOException {
		trace("write", file);
		Files.createDirectories(file.toAbsolutePath().getParent());
		Files.writeString(file, text, StandardCharsets.UTF_8);
	}

	/** Copies the bytes exactly, failing when {@code target} exists. */
	public void copy(Path source, Path target) throws IOException {
		trace("copy", source);
		Files.copy(source, target);
	}

	public boolean sameContent(Path a, Path b) throws IOException {
		trace("compare", b);
		return Files.mismatch(a, b) == -1;
	}

	/** Moves {@code staged} over {@code target} in one step, so readers see the old file or the new one. */
	public void replace(Path staged, Path target) throws IOException {
		trace("replace", target);
		Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}

	/** Moves {@code source} to {@code target}, failing when {@code target} exists. */
	public void moveNew(Path source, Path target) throws IOException {
		trace("create", target);
		Files.move(source, target);
	}

	public void delete(Path file) {
		try {
			Files.deleteIfExists(file);
		} catch (IOException e) {
			LOGGER.warn("Could not delete {}", file.getFileName());
		}
	}

	/** Called for every access. Tests override it to count reads and writes. */
	protected void trace(String operation, Path file) {
		if (TRACE) LOGGER.info("settings-io {} {} thread={}", operation, file.getFileName(), Thread.currentThread().getName());
	}

	/** Why a file could not be read, without the exception's message, which can contain paths or text. */
	public static String reason(IOException e) {
		if (e instanceof NoSuchFileException) return "the file does not exist";
		if (e instanceof AccessDeniedException) return "access was denied";
		if (e instanceof java.nio.charset.CharacterCodingException) return "the file is not UTF-8 text";
		return "the read failed";
	}
}
