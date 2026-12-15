package net.caramel.sphinx.modules.locksmith;

import com.mojang.serialization.DataResult;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.List;

/** Reads the record lists Locksmith saves, refusing files whose layout is not the one Locksmith writes. */
final class SavedRecords {
	private SavedRecords() {
	}

	/**
	 * Returns the compound records under {@code key}. A missing list, a value of another type or a list
	 * holding something other than records is an error, so Minecraft treats the file as unreadable
	 * instead of loading it as empty and saving the empty copy over it.
	 */
	static DataResult<List<CompoundTag>> list(CompoundTag nbt, String key) {
		if (!(nbt.get(key) instanceof ListTag list)) {
			return DataResult.error(() -> "no " + key + " list");
		}
		List<CompoundTag> records = new ArrayList<>(list.size());
		for (Tag tag : list) {
			if (!(tag instanceof CompoundTag record)) return DataResult.error(() -> key + " holds a " + tag.getType().getName());
			records.add(record);
		}
		return DataResult.success(records);
	}
}
