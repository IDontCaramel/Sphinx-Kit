package net.caramel.sk.core;

import net.caramel.sk.modules.density.config.DensitySettings;
import net.caramel.sk.modules.itemmanager.ItemManagerSettings;
import net.caramel.sk.modules.locksmith.LocksmithSettings;
import net.caramel.sk.modules.sentinel.config.SentinelConfig;
import net.caramel.sk.modules.totem.TotemSettings;
import net.caramel.sk.modules.towns.TownsSettings;

import java.util.List;

/** The built-in modules' settings formats, without starting the modules. */
public final class TestModules {
	public static final List<SkConfig.ModuleFormat> ALL = List.of(
			new SkConfig.ModuleFormat("locksmith", "Locksmith", LocksmithSettings.FORMAT),
			new SkConfig.ModuleFormat("sentinel", "Sentinel", SentinelConfig.FORMAT),
			new SkConfig.ModuleFormat("density", "are-you-dense (ayd)", DensitySettings.FORMAT),
			new SkConfig.ModuleFormat("item-manager", "Item Manager", ItemManagerSettings.FORMAT),
			new SkConfig.ModuleFormat("towns", "Towns", TownsSettings.FORMAT),
			new SkConfig.ModuleFormat("totem", "Totem", TotemSettings.FORMAT));

	private TestModules() {
	}

	/** One module's section of a combined file. */
	public static SkConfig.Section section(String id, String text) {
		SkConfig.Document document = SkConfig.parse(text, ALL);
		if (!document.usable()) throw new AssertionError(document.problems().toString());
		return SkConfig.section(document, module(id));
	}

	/** The problems found in one module's section, as status shows them. */
	public static List<String> problems(String id, String text) {
		return section(id, text).problems().stream().map(ConfigProblem::toString).toList();
	}

	public static SkConfig.ModuleFormat module(String id) {
		return ALL.stream().filter(module -> module.id().equals(id)).findFirst().orElseThrow();
	}
}
