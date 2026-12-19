package net.caramel.sk.core;

import net.caramel.sk.modules.density.config.DensitySettings;
import net.caramel.sk.modules.density.config.OreDensityConfig;
import net.caramel.sk.modules.itemmanager.ItemManagerSettings;
import net.caramel.sk.modules.locksmith.LocksmithSettings;
import net.caramel.sk.modules.sentinel.config.SentinelConfig;
import net.caramel.sk.modules.towns.TownsSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigDiagnosticsTest {
	private static final String FAKE_SECRET = "FAKE-SECRET-7f3a";

	@TempDir
	Path config;

	final ConfigStoreTest.Probe io = new ConfigStoreTest.Probe();
	ConfigStoreTest.Fake<LocksmithSettings> locksmith;
	ConfigStore store;

	private Path file() {
		return config.resolve("sphinx-kit/sphinx-kit.toml");
	}

	/** Starts the stand-in modules. Sentinel falls back to its defaults on invalid settings, as the real one does. */
	private ConfigStore start() {
		locksmith = new ConfigStoreTest.Fake<>("locksmith", "Locksmith", LocksmithSettings.FORMAT);
		var sentinel = new ConfigStoreTest.Fake<>("sentinel", "Sentinel", SentinelConfig.FORMAT);
		var density = new ConfigStoreTest.Fake<OreDensityConfig>("density", "are-you-dense (ayd)", DensitySettings.FORMAT);
		var items = new ConfigStoreTest.Fake<>("item-manager", "Item Manager", ItemManagerSettings.FORMAT);
		var towns = new ConfigStoreTest.Fake<>("towns", "Towns", TownsSettings.FORMAT);
		List<ConfigStoreTest.Fake<?>> modules = List.of(locksmith, sentinel, density, items, towns);
		store = ConfigStore.open(config, modules, io);
		List<ModuleRegistry.Entry> entries = new ArrayList<>();
		for (ConfigStoreTest.Fake<?> module : modules) {
			SkConfig.Section section = store.startupSection(module.id());
			ModuleRegistry.State state = !section.enabled() ? ModuleRegistry.State.DISABLED
					: section.valid() || module == sentinel ? ModuleRegistry.State.ENABLED
					: ModuleRegistry.State.FAILED;
			if (state == ModuleRegistry.State.ENABLED) enable(module, section.valid() ? section.settings() : module.format().defaults());
			entries.add(new ModuleRegistry.Entry(module, state, state == ModuleRegistry.State.FAILED ? "invalid settings" : null));
		}
		store.started(entries);
		io.counts.clear();
		return store;
	}

	@SuppressWarnings("unchecked")
	private static <S> void enable(ConfigStoreTest.Fake<S> module, Object settings) {
		module.enable((S) settings);
	}

	private List<String> status() {
		return ConfigDiagnostics.status(store, store.inspect(), entry -> List.of("running"));
	}

	private void edit(String from, String to) throws IOException {
		String text = Files.readString(file());
		assertTrue(text.contains(from), from);
		Files.writeString(file(), text.replace(from, to));
	}

	/** Where the value after {@code prefix} sits in the file, as status reports it. */
	private String at(String prefix) throws IOException {
		List<String> lines = Files.readString(file()).lines().toList();
		for (int i = 0; i < lines.size(); i++) {
			int column = lines.get(i).indexOf(prefix);
			if (column >= 0) return SkConfig.SHOWN + " · line " + (i + 1) + ", column " + (column + prefix.length() + 1);
		}
		throw new AssertionError(prefix);
	}

	private static void assertNoSecret(List<String> lines) {
		lines.forEach(line -> assertFalse(line.contains(FAKE_SECRET), line));
	}

	@Test
	void validFileReportsNoProblemsAndEachModule() {
		start();
		assertEquals(List.of(
				"config/sphinx-kit/sphinx-kit.toml: no problems found",
				"locksmith: enabled", "  running",
				"sentinel: enabled", "  running",
				"density: enabled", "  running",
				"item-manager: enabled", "  running",
				"towns: enabled", "  running"), status());
	}

	@Test
	void statusReadsTheFileOnceAndChangesNothing() throws IOException {
		start();
		edit("default_spawn_radius = 100", "default_spawn_radius = -5");
		String before = Files.readString(file());
		status();
		assertEquals(Map.of("read sphinx-kit.toml", 1), io.counts);
		assertEquals(before, Files.readString(file()));
		assertEquals(new LocksmithSettings(100), locksmith.current);
		assertTrue(store.failures().isEmpty());
	}

	@Test
	void invalidSettingIsReportedBeforeReloadAndAfterUntilApplied() throws IOException {
		start();
		edit("default_spawn_radius = 100", "default_spawn_radius = -5");
		String where = at("default_spawn_radius = ");
		String detail = "Locksmith · locksmith.default_spawn_radius must be a whole number of at least 0.";

		List<String> before = status();
		assertEquals(List.of(where, detail, "A reload would keep the current Locksmith settings."), before.subList(0, 3));
		assertEquals("locksmith: enabled", before.get(3));

		store.reloadAll();
		assertEquals(new LocksmithSettings(100), locksmith.current);
		assertEquals(List.of(where, detail, "Last reload failed for Locksmith. Previous settings remain active."), status().subList(0, 3));

		edit("default_spawn_radius = -5", "default_spawn_radius = 40");
		assertEquals(List.of(where, detail, "Last reload failed for Locksmith. Previous settings remain active.",
				"The Locksmith settings are valid now. Run /sphinx-kit reload to apply them."), status().subList(0, 4));

		store.reloadAll();
		assertEquals(new LocksmithSettings(40), locksmith.current);
		assertEquals("config/sphinx-kit/sphinx-kit.toml: no problems found", status().getFirst());
	}

	@Test
	void independentProblemsAreEachReported() throws IOException {
		start();
		edit("default_spawn_radius = 100", "default_spawn_radius = -5");
		edit("count_bundle_contents = true", "count_bundle_contents = 3");
		edit("max_days = 365", "max_days = 0");
		List<String> lines = status();
		assertTrue(lines.contains("Locksmith · locksmith.default_spawn_radius must be a whole number of at least 0."), lines::toString);
		assertTrue(lines.contains("Sentinel · sentinel.bans.max_days must be at least 1."), lines::toString);
		assertTrue(lines.contains("Item Manager · item-manager.count_bundle_contents must be true or false."), lines::toString);
		assertTrue(lines.contains(at("max_days = ")), lines::toString);
	}

	@Test
	void unappliedValidChangeIsNotDescribedAsActive() throws IOException {
		start();
		edit("default_spawn_radius = 100", "default_spawn_radius = 50");
		assertEquals("The Locksmith settings in the file are not active yet. Run /sphinx-kit reload to apply them.", status().getFirst());
	}

	@Test
	void switchChangeIsAPendingRestartNotAnError() throws IOException {
		start();
		edit("[locksmith]\nenabled = true", "[locksmith]\nenabled = false");
		List<String> lines = status();
		assertEquals("config/sphinx-kit/sphinx-kit.toml: no problems found", lines.getFirst());
		assertTrue(lines.contains("locksmith: enabled (disabled after restart)"), lines::toString);
	}

	@Test
	void malformedFileKeepsEverySettingAndHidesItsText() throws IOException {
		start();
		edit("token = \"\"", "token = \"" + FAKE_SECRET + "\"\nguild_id = = \"" + FAKE_SECRET + "\"");
		String where = at("guild_id = ").replaceAll(", column \\d+", "");

		List<String> before = status();
		assertNoSecret(before);
		assertTrue(before.getFirst().startsWith(where), before::toString);
		assertEquals("Invalid TOML. A reload would apply no settings.", before.get(1));

		List<String> reload = store.reloadAll();
		assertNoSecret(reload);
		List<String> after = status();
		assertNoSecret(after);
		assertEquals("Invalid TOML. No settings were applied.", after.get(1));

		edit("\nguild_id = = \"" + FAKE_SECRET + "\"", "");
		List<String> fixed = status();
		assertNoSecret(fixed);
		assertEquals("Invalid TOML. No settings were applied.", fixed.get(1));
		assertEquals("The file is valid now. Run /sphinx-kit reload to apply it.", fixed.get(2));

		store.reloadAll();
		assertEquals("config/sphinx-kit/sphinx-kit.toml: no problems found", status().getFirst());
	}

	@Test
	void invalidSentinelIdNeverShowsTheValue() throws IOException {
		start();
		edit("guild_id = \"\"", "guild_id = \"" + FAKE_SECRET + "\"");
		List<String> lines = status();
		assertNoSecret(lines);
		assertEquals(List.of(at("guild_id = "),
				"Sentinel · sentinel.discord.guild_id must be empty or a Discord ID of 17 to 20 digits.",
				"A reload would keep the current Sentinel settings."), lines.subList(0, 3));
		assertNoSecret(store.reloadAll());
		assertEquals("Last reload failed for Sentinel. Previous settings remain active.", status().get(2));
	}

	@Test
	void missingFileNamesTheFileAndTheOperation() throws IOException {
		start();
		Files.delete(file());
		assertEquals(List.of("config/sphinx-kit/sphinx-kit.toml",
				"Could not read the file: the file does not exist. A reload would apply no settings."), status().subList(0, 2));
		store.reloadAll();
		assertEquals("Could not read the file: the file does not exist. No settings were applied.", status().get(1));
	}

	@Test
	void moduleThatFailedToStartSaysARestartIsNeeded() throws IOException {
		Files.createDirectories(file().getParent());
		start();
		edit("default_spawn_radius = 100", "default_spawn_radius = -5");
		start();
		List<String> lines = status();
		assertEquals("Locksmith · locksmith.default_spawn_radius must be a whole number of at least 0.", lines.get(1));
		assertEquals("Locksmith did not start. Fix this, then restart the server.", lines.get(2));
		assertTrue(lines.contains("locksmith: failed"), lines::toString);
		assertTrue(lines.contains("  error: invalid settings"), lines::toString);

		edit("default_spawn_radius = -5", "default_spawn_radius = 5");
		assertEquals("The Locksmith settings are valid now. Restart the server to start Locksmith.", status().getFirst());
	}

	@Test
	void startupFallbackIsReportedUntilAReloadApplies() throws IOException {
		start();
		edit("max_days = 365", "max_days = 0");
		start();
		List<String> lines = status();
		assertEquals("Sentinel · sentinel.bans.max_days must be at least 1.", lines.get(1));
		assertEquals("Sentinel started with its default settings because its settings were invalid.", lines.get(2));
		assertTrue(lines.contains("sentinel: enabled"), lines::toString);

		edit("max_days = 0", "max_days = 30");
		assertEquals("The Sentinel settings are valid now. Run /sphinx-kit reload to apply them.", status().get(3));
		store.reloadAll();
		assertEquals("config/sphinx-kit/sphinx-kit.toml: no problems found", status().getFirst());
	}

	@Test
	void failedSaveLeavesTheFileAndStatusClean() throws IOException {
		start();
		io.failReplace = true;
		String error = store.edit("locksmith", section -> List.of(new TomlEdit.Put(List.of("locksmith"), "default_spawn_radius", 7)));
		assertTrue(error.startsWith("could not save config/sphinx-kit/sphinx-kit.toml"), error);
		assertEquals(new LocksmithSettings(100), locksmith.current);
		assertEquals("config/sphinx-kit/sphinx-kit.toml: no problems found", status().getFirst());
	}
}
