package net.caramel.sphinx.core;

import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.UnaryOperator;

/** Copies settings from a standalone mod's config file once. The original stays where it was. */
public final class LegacyImport {
	private LegacyImport() {
	}

	/**
	 * Writes {@code adapt} applied to the legacy file's text to {@code destination}, unless the destination
	 * exists. The file appears whole or not at all, so an interrupted import is retried on the next start.
	 * Returns true when the legacy file was imported.
	 */
	public static boolean copyIfAbsent(Path legacy, Path destination, UnaryOperator<String> adapt, Logger logger) throws IOException {
		if (Files.exists(destination) || Files.notExists(legacy)) return false;
		Files.createDirectories(destination.getParent());
		Path staged = destination.resolveSibling(destination.getFileName() + ".import");
		try {
			Files.writeString(staged, adapt.apply(Files.readString(legacy)));
			Files.move(staged, destination, StandardCopyOption.ATOMIC_MOVE);
		} finally {
			Files.deleteIfExists(staged);
		}
		logger.info("Imported settings from {} into {}. The original file was left in place.", legacy, destination);
		return true;
	}
}
