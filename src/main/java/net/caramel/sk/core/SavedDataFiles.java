package net.caramel.sk.core;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;

/** Protects the modules' files in the world's data folder. */
public final class SavedDataFiles {
	private static final Logger LOGGER = LoggerFactory.getLogger("sphinx-kit");

	private SavedDataFiles() {
	}

	/**
	 * Minecraft replaces saved data it cannot read with an empty copy and writes that over the file.
	 * That would lose every record in it, so stop the server before anything is saved.
	 */
	public static boolean verifyReadable(MinecraftServer started, SavedDataType<?> type) {
		Path file = type.id().withSuffix(".dat").resolveAgainst(started.getWorldPath(LevelResource.DATA));
		if (Files.notExists(file) || started.getDataStorage().get(type) != null) return true;
		LOGGER.error("Could not read {}. Sphinx Kit stops the server so the file is not overwritten. "
				+ "Restore the file from a backup, or move it away to start without it.", file);
		started.halt(false);
		return false;
	}
}
