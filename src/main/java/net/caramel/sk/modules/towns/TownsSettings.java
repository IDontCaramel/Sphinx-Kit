package net.caramel.sk.modules.towns;

import net.caramel.sk.core.SettingsFormat;

import java.util.List;
import java.util.Set;

/** Town sizes in {@code [towns]}. Both numbers count the owner. */
public record TownsSettings(int minPlayers, int maxPlayers) {
	public static final SettingsFormat<TownsSettings> FORMAT = new SettingsFormat<>(
			table -> {
				table.allowOnly(Set.of("min_players", "max_players"));
				String requirement = "must be a whole number of at least 1";
				int min = table.integer("min_players", 3, 1, Integer.MAX_VALUE, requirement);
				int max = table.integer("max_players", 10, 1, Integer.MAX_VALUE, requirement);
				if (max < min) throw table.problem("max_players", "must be at least min_players");
				return new TownsSettings(min, max);
			},
			(settings, table) -> {
				table.put("min_players", settings.minPlayers());
				table.put("max_players", settings.maxPlayers());
			},
			List.of());
}
