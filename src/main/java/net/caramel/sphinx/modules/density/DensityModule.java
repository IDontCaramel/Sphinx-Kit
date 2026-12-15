package net.caramel.sphinx.modules.density;

import net.caramel.sphinx.core.LegacyImport;
import net.caramel.sphinx.core.SphinxModule;
import net.caramel.sphinx.modules.density.command.AydCommands;
import net.caramel.sphinx.modules.density.config.OreDensityConfig;
import net.caramel.sphinx.modules.density.config.OreDensityConfigFile;
import net.caramel.sphinx.modules.density.worldgen.OreFamily;
import net.caramel.sphinx.modules.density.worldgen.RateScalePlacementModifier;
import net.caramel.sphinx.modules.density.worldgen.WorldgenState;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** Ore density multipliers, formerly the Are You Dense mod. */
public final class DensityModule implements SphinxModule {
	public static final Logger LOGGER = LoggerFactory.getLogger("sphinx/density");
	/** Kept from Are You Dense, so generated placement data keeps the same identifier. */
	public static final String LEGACY_NAMESPACE = "are-you-dense";

	private static volatile boolean active;
	private OreDensityConfigFile configFile;

	/** False when the module is switched off; the registry mixin then leaves world generation alone. */
	public static boolean isActive() {
		return active;
	}

	@Override
	public String id() {
		return "density";
	}

	@Override
	public void enable(Path configDir) throws IOException {
		Path file = configDir.resolve("density.toml");
		LegacyImport.copyIfAbsent(FabricLoader.getInstance().getConfigDir().resolve("are-you-dense.toml"), file, text -> text, LOGGER);
		configFile = new OreDensityConfigFile(file);
		var result = configFile.load();
		result.issues().forEach(issue -> LOGGER.warn("config issue for {}: {}", issue.key(), issue.message()));
		WorldgenState.initialize(result.config());

		Registry.register(BuiltInRegistries.PLACEMENT_MODIFIER_TYPE, Identifier.fromNamespaceAndPath(LEGACY_NAMESPACE, "rate_scale"),
				RateScalePlacementModifier.CODEC);
		AydCommands.setConfigFile(configFile);
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> AydCommands.register(dispatcher));
		active = true;
	}

	@Override
	public String reload() throws IOException {
		// The same lock as /ayd edits, so an edit made during the reload is not replaced by older settings.
		synchronized (configFile) {
			OreDensityConfigFile.ParseResult result;
			try {
				result = configFile.load();
			} catch (IOException e) {
				throw new IOException("density.toml: " + e.getMessage(), e);
			}
			if (!result.issues().isEmpty()) {
				var issue = result.issues().getFirst();
				throw new IOException("density.toml: " + issue.key() + ": " + issue.message());
			}
			WorldgenState.publishSavedConfig(result.config());
		}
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
