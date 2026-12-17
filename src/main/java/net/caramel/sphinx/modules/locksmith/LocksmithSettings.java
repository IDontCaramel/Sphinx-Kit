package net.caramel.sphinx.modules.locksmith;

import net.caramel.sphinx.core.SettingsException;
import net.caramel.sphinx.core.SettingsFormat;
import net.caramel.sphinx.core.SettingsTable;

import java.util.List;
import java.util.Set;

/** Locksmith's settings in {@code [locksmith]}. Shops and regions are saved with the world instead. */
public record LocksmithSettings(int defaultSpawnRadius) {
	public static final SettingsFormat<LocksmithSettings> FORMAT = new SettingsFormat<>(
			table -> {
				table.allowOnly(Set.of("default_spawn_radius"));
				return new LocksmithSettings(radius(table));
			},
			(settings, table) -> table.put("default_spawn_radius", settings.defaultSpawnRadius()),
			List.of(new SettingsFormat.LegacySource<>("sphinx/locksmith.toml", root -> {
				root.allowOnly(Set.of("shops"));
				SettingsTable shops = root.table("shops");
				shops.allowOnly(Set.of("default_spawn_radius"));
				return new LocksmithSettings(radius(shops));
			})));

	private static int radius(SettingsTable table) throws SettingsException {
		return table.integer("default_spawn_radius", 100, 0, Integer.MAX_VALUE, "must be a whole number of at least 0");
	}
}
