package net.caramel.sphinx.core;

import java.util.List;

/** One change to a key in TOML text. {@link TomlText#apply} carries it out and checks the result. */
public sealed interface TomlEdit {
	/** Sets {@code key} in {@code table}, adding the key or the table when absent. */
	record Put(List<String> table, String key, Object value) implements TomlEdit {
		public Put {
			table = List.copyOf(table);
		}
	}

	/** Removes {@code key} from {@code table}. Does nothing when it is absent. */
	record Remove(List<String> table, String key) implements TomlEdit {
		public Remove {
			table = List.copyOf(table);
		}
	}

	/** Removes the {@code [table]} header when nothing is left in the table. */
	record DropEmptyTable(List<String> table) implements TomlEdit {
		public DropEmptyTable {
			table = List.copyOf(table);
		}
	}
}
