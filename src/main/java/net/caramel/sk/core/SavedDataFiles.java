package net.caramel.sk.core;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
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

	/** Reject partial decodes so Minecraft cannot silently drop unreadable entries on the next save. */
	public static <A> Codec<A> strict(Codec<A> codec) {
		return codec.mapResult(new Codec.ResultFunction<>() {
			@Override
			public <T> DataResult<Pair<A, T>> apply(DynamicOps<T> ops, T input, DataResult<Pair<A, T>> result) {
				return result.error().<DataResult<Pair<A, T>>>map(error -> DataResult.error(error::message)).orElse(result);
			}

			@Override
			public <T> DataResult<T> coApply(DynamicOps<T> ops, A input, DataResult<T> result) {
				return result;
			}
		});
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
