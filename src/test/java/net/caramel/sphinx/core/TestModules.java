package net.caramel.sphinx.core;

import net.caramel.sphinx.modules.density.config.DensitySettings;
import net.caramel.sphinx.modules.itemmanager.ItemManagerSettings;
import net.caramel.sphinx.modules.locksmith.LocksmithSettings;
import net.caramel.sphinx.modules.sentinel.config.SentinelConfig;

import java.util.List;

/** The built-in modules' settings formats, without starting the modules. */
public final class TestModules {
	public static final List<SphinxConfig.ModuleFormat> ALL = List.of(
			new SphinxConfig.ModuleFormat("locksmith", "Locksmith", LocksmithSettings.FORMAT),
			new SphinxConfig.ModuleFormat("sentinel", "Sentinel", SentinelConfig.FORMAT),
			new SphinxConfig.ModuleFormat("density", "Density", DensitySettings.FORMAT),
			new SphinxConfig.ModuleFormat("item-manager", "Item Manager", ItemManagerSettings.FORMAT));

	private TestModules() {
	}

	/** One module's section of a combined file. */
	public static SphinxConfig.Section section(String id, String text) {
		SphinxConfig.Document document = SphinxConfig.parse(text, ALL);
		if (!document.usable()) throw new AssertionError(document.problems().toString());
		return SphinxConfig.section(document, module(id));
	}

	/** The problems found in one module's section, as status shows them. */
	public static List<String> problems(String id, String text) {
		return section(id, text).problems().stream().map(ConfigProblem::toString).toList();
	}

	public static SphinxConfig.ModuleFormat module(String id) {
		return ALL.stream().filter(module -> module.id().equals(id)).findFirst().orElseThrow();
	}
}
