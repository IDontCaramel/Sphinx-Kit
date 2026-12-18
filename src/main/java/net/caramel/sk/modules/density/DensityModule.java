package net.caramel.sk.modules.density;

import net.caramel.sk.core.SettingsFormat;
import net.caramel.sk.core.SkModule;
import net.caramel.sk.modules.density.command.AydCommands;
import net.caramel.sk.modules.density.config.DensitySettings;
import net.caramel.sk.modules.density.config.OreDensityConfig;
import net.caramel.sk.modules.density.worldgen.OreFamily;
import net.caramel.sk.modules.density.worldgen.RateScalePlacementModifier;
import net.caramel.sk.modules.density.worldgen.WorldgenState;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/** Are You Dense (ayd): ore density multipliers. */
public final class DensityModule implements SkModule<OreDensityConfig> {
	public static final Logger LOGGER = LoggerFactory.getLogger("sphinx-kit/density");
	/** Kept from Are You Dense, so generated placement data keeps the same identifier. */
	public static final String LEGACY_NAMESPACE = "are-you-dense";

	private static volatile boolean active;

	/** False when the module is switched off; the registry mixin then leaves world generation alone. */
	public static boolean isActive() {
		return active;
	}

	@Override
	public String id() {
		return "density";
	}

	@Override
	public String name() {
		return "are-you-dense (ayd)";
	}

	@Override
	public SettingsFormat<OreDensityConfig> format() {
		return DensitySettings.FORMAT;
	}

	@Override
	public void enable(OreDensityConfig settings) {
		WorldgenState.initialize(settings);
		Registry.register(BuiltInRegistries.PLACEMENT_MODIFIER_TYPE, Identifier.fromNamespaceAndPath(LEGACY_NAMESPACE, "rate_scale"),
				RateScalePlacementModifier.CODEC);
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> AydCommands.register(dispatcher));
		active = true;
	}

	/** Saved multipliers wait for a restart: the active ones were fixed when the registries loaded. */
	@Override
	public void apply(OreDensityConfig settings) {
		WorldgenState.publishSavedConfig(settings);
	}

	@Override
	public String reloaded() {
		return pendingFamilies() == 0 ? "ok" : "ok, ore changes apply after a restart to newly generated chunks";
	}

	@Override
	public List<String> status() {
		int families = WorldgenState.catalog().families().size();
		long changed = WorldgenState.catalog().families().stream()
				.filter(family -> WorldgenState.activeMultiplier(family) != 1.0).count();
		int pending = pendingFamilies();
		return List.of(
				"ore families: " + families + ", with active multipliers: " + changed,
				pending == 0 ? "no pending ore changes" : pending + " ore families change after a restart");
	}

	private static int pendingFamilies() {
		OreDensityConfig saved = WorldgenState.savedConfig();
		int pending = 0;
		for (OreFamily family : WorldgenState.catalog().families()) {
			double next = family.blockIds().stream().map(saved.overrides()::get)
					.filter(value -> value != null).findFirst().orElse(1.0);
			if (Double.compare(next, WorldgenState.activeMultiplier(family)) != 0) pending++;
		}
		return pending;
	}
}
