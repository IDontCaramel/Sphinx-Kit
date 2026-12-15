package net.caramel.sphinx;

import net.caramel.sphinx.core.ModuleRegistry;
import net.caramel.sphinx.core.SphinxCommands;
import net.caramel.sphinx.core.SphinxConfig;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

/** Reads the module switches and starts the selected modules before the registries load. */
public final class SphinxKit implements ModInitializer {
	public static final String MOD_ID = "sphinx";

	public static String version() {
		return FabricLoader.getInstance().getModContainer(MOD_ID)
				.map(mod -> mod.getMetadata().getVersion().getFriendlyString())
				.orElse("unknown");
	}

	@Override
	public void onInitialize() {
		Path configDir = FabricLoader.getInstance().getConfigDir().resolve("sphinx");
		Path file = configDir.resolve("sphinx.toml");
		Map<String, Boolean> switches;
		try {
			switches = SphinxConfig.load(file, ModuleRegistry.ids());
		} catch (IOException e) {
			// No earlier settings exist at startup, so guessing which modules to run could expose shops or bans.
			throw new IllegalStateException("Sphinx Kit cannot start: " + file + " is invalid: " + e.getMessage(), e);
		}
		ModuleRegistry.start(switches, configDir);
		SphinxCommands.register(file, switches);
	}
}
