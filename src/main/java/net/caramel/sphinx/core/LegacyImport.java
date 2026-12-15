package net.caramel.sphinx.core;

import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Copies settings from a standalone mod's config file once. The original stays where it was. */
public final class LegacyImport {
	private LegacyImport() {
	}

	/** Returns true when the legacy file was copied. Does nothing once the destination exists. */
	public static boolean copyIfAbsent(Path legacy, Path destination, Logger logger) throws IOException {
		if (Files.exists(destination) || Files.notExists(legacy)) return false;
		Files.createDirectories(destination.getParent());
		Files.copy(legacy, destination);
		logger.info("Imported settings from {} into {}. The original file was left in place.", legacy, destination);
		return true;
	}
}
