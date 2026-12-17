package net.caramel.sphinx.modules.density.config;

import com.fasterxml.jackson.databind.JsonNode;
import net.caramel.sphinx.core.SettingsException;
import net.caramel.sphinx.core.SettingsFormat;
import net.caramel.sphinx.core.SettingsTable;
import net.caramel.sphinx.core.TomlEdit;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Density's settings in {@code [density]}: ore multipliers by block ID under {@code [density.ores]}. */
public final class DensitySettings {
	private static final List<String> ORES = List.of("density", "ores");

	public static final SettingsFormat<OreDensityConfig> FORMAT = new SettingsFormat<>(
			table -> {
				table.allowOnly(Set.of("ores"));
				return ores(table.table("ores"));
			},
			(config, table) -> {
				var ores = table.table("ores");
				config.overrides().forEach((id, value) -> ores.put(id.toString(), value));
			},
			// Are You Dense and the split density.toml read only [ores] and ignored anything else.
			List.of(new SettingsFormat.LegacySource<>("sphinx/density.toml", root -> ores(root.table("ores"))),
					new SettingsFormat.LegacySource<>("are-you-dense.toml", root -> ores(root.table("ores")))));

	private DensitySettings() {
	}

	private static OreDensityConfig ores(SettingsTable ores) throws SettingsException {
		Map<Identifier, Double> values = new HashMap<>();
		List<SettingsException.Issue> issues = new ArrayList<>();
		for (Map.Entry<String, JsonNode> entry : ores.entries()) {
			Identifier id = parseId(entry.getKey());
			JsonNode raw = entry.getValue();
			if (id == null) {
				issues.add(new SettingsException.Issue(ores.path(entry.getKey()), "is not a valid block ID"));
			} else if (!raw.isNumber() || !Double.isFinite(raw.doubleValue()) || raw.doubleValue() < OreDensityConfig.MIN
					|| raw.doubleValue() > OreDensityConfig.MAX) {
				issues.add(new SettingsException.Issue(ores.path(entry.getKey()), "must be a number from 0 to 10"));
			} else {
				values.put(id, raw.doubleValue());
			}
		}
		if (!issues.isEmpty()) throw new SettingsException(issues);
		return new OreDensityConfig(values);
	}

	private static Identifier parseId(String key) {
		try {
			return Identifier.tryParse(key);
		} catch (RuntimeException e) {
			return null;
		}
	}

	/**
	 * The edits that turn the saved {@code [density.ores]} table into {@code next}. Keys keep the spelling the
	 * file uses, so {@code diamond_ore} is updated rather than joined by {@code "minecraft:diamond_ore"}.
	 */
	public static List<TomlEdit> edits(JsonNode section, OreDensityConfig next) {
		List<TomlEdit> edits = new ArrayList<>();
		Map<Identifier, String> written = new HashMap<>();
		for (Iterator<String> keys = section.path("ores").fieldNames(); keys.hasNext(); ) {
			String key = keys.next();
			Identifier id = parseId(key);
			if (id != null) written.put(id, key);
			if (id == null || !next.overrides().containsKey(id)) edits.add(new TomlEdit.Remove(ORES, key));
		}
		next.overrides().forEach((id, value) -> {
			JsonNode current = section.path("ores").path(written.getOrDefault(id, id.toString()));
			if (!current.isNumber() || current.doubleValue() != value) {
				edits.add(new TomlEdit.Put(ORES, written.getOrDefault(id, id.toString()), value));
			}
		});
		return edits;
	}
}
