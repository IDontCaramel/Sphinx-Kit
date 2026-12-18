package net.caramel.sphinx;

import net.caramel.sphinx.core.ConfigStore;
import net.caramel.sphinx.core.ModuleRegistry;
import net.caramel.sphinx.core.SettingsFiles;
import net.caramel.sphinx.core.SphinxCommands;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;

/** Reads the settings and starts the selected modules before the registries load. */
public final class SphinxKit implements ModInitializer {
	public static final String MOD_ID = "sphinx";

	public static String version() {
		return FabricLoader.getInstance().getModContainer(MOD_ID)
				.map(mod -> mod.getMetadata().getVersion().getFriendlyString())
				.orElse("unknown");
	}

	@Override
	public void onInitialize() {
		// Throws when the settings cannot be read: no earlier settings exist at startup, and guessing which
		// modules to run could expose shops or bans.
		ConfigStore store = ConfigStore.open(FabricLoader.getInstance().getConfigDir(), ModuleRegistry.BUILT_IN, SettingsFiles.DEFAULT);
		ModuleRegistry.start(store);
		SphinxCommands.register(store);
	}
}
