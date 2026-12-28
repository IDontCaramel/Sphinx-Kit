package net.caramel.sk.modules.totem;

import net.caramel.sk.core.SettingsFormat;

import java.util.List;
import java.util.Set;

/** The wait between two totem uses in {@code [totem]}, in seconds. 0 means no wait. */
public record TotemSettings(int cooldown) {
	static final String COOLDOWN_KEY = "cooldown_seconds";

	public static final SettingsFormat<TotemSettings> FORMAT = new SettingsFormat<>(
			table -> {
				table.allowOnly(Set.of(COOLDOWN_KEY));
				return new TotemSettings(table.integer(COOLDOWN_KEY, 30, 0, Integer.MAX_VALUE, "must be a whole number of at least 0"));
			},
			(settings, table) -> table.put(COOLDOWN_KEY, settings.cooldown()),
			List.of());
}
