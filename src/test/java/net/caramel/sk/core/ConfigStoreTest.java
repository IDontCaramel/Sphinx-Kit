package net.caramel.sk.core;

import com.fasterxml.jackson.databind.node.ObjectNode;
import net.caramel.sk.modules.density.config.DensitySettings;
import net.caramel.sk.modules.density.config.OreDensityConfig;
import net.caramel.sk.modules.itemmanager.ItemManagerSettings;
import net.caramel.sk.modules.itemmanager.ItemRule;
import net.caramel.sk.modules.locksmith.LocksmithSettings;
import net.caramel.sk.modules.sentinel.config.SentinelConfig;
import net.caramel.sk.modules.towns.TownsSettings;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigStoreTest {
	/** Stands in for a module: records the settings it was given. */
	static final class Fake<S> implements SkModule<S> {
		final String id;
		final String name;
		final SettingsFormat<S> format;
		final List<S> applied = Collections.synchronizedList(new ArrayList<>());
		volatile S current;

		Fake(String id, String name, SettingsFormat<S> format) {
			this.id = id;
			this.name = name;
			this.format = format;
		}

		@Override public String id() { return id; }
		@Override public String name() { return name; }
		@Override public SettingsFormat<S> format() { return format; }
		@Override public void enable(S settings) { current = settings; }
		@Override public void apply(S settings) { current = settings; applied.add(settings); }
		@Override public List<String> status() { return List.of(); }
	}

	/** Counts accesses by operation and file name, and can fail the next replace. */
	static final class Probe extends SettingsFiles {
		final Map<String, Integer> counts = new ConcurrentHashMap<>();
		volatile boolean failReplace;

		@Override
		protected void trace(String operation, Path file) {
			counts.merge(operation + " " + file.getFileName(), 1, Integer::sum);
		}

		@Override
		public void replace(Path staged, Path target) throws IOException {
			if (failReplace) {
				trace("failed-replace", target);
				throw new IOException("simulated failed move");
			}
			super.replace(staged, target);
		}
	}

	@TempDir
	Path config;

	Fake<LocksmithSettings> locksmith;
	Fake<SentinelConfig> sentinel;
	Fake<OreDensityConfig> density;
	Fake<ItemManagerSettings> items;
	final Probe io = new Probe();

	@Test
	void migratesPreviousToolkitConfigWithoutChangingIt() throws IOException {
		start();
		String original = Files.readString(file()).replace("[density]\nenabled = true", "[density]\nenabled = false");
		Files.delete(file());
		Path previous = write("sphinx/sphinx.toml", original);
		ConfigStore store = start();
		assertEquals(original, Files.readString(previous));
		assertEquals(original, Files.readString(file()));
		assertFalse(store.savedSwitches().get("density"));
	}

	private Path file() {
		return config.resolve("sphinx-kit/sphinx-kit.toml");
	}

	private Path write(String relative, String text) throws IOException {
		Path path = config.resolve(relative);
		Files.createDirectories(path.getParent());
		Files.writeString(path, text);
		return path;
	}

	/** Starts the stand-in modules the way the registry does, every one enabled when its switch is on. */
	private ConfigStore start() {
		locksmith = new Fake<>("locksmith", "Locksmith", LocksmithSettings.FORMAT);
		sentinel = new Fake<>("sentinel", "Sentinel", SentinelConfig.FORMAT);
		density = new Fake<>("density", "are-you-dense (ayd)", DensitySettings.FORMAT);
		items = new Fake<>("item-manager", "Item Manager", ItemManagerSettings.FORMAT);
		var towns = new Fake<>("towns", "Towns", TownsSettings.FORMAT);
		List<Fake<?>> modules = List.of(locksmith, sentinel, density, items, towns);
		ConfigStore store = ConfigStore.open(config, modules, io);
		List<ModuleRegistry.Entry> entries = new ArrayList<>();
		for (Fake<?> module : modules) entries.add(enable(module, store.startupSection(module.id())));
		store.started(entries);
		io.counts.clear();
		return store;
	}

	@SuppressWarnings("unchecked")
	private static <S> ModuleRegistry.Entry enable(Fake<S> module, SkConfig.Section section) {
		if (!section.enabled()) return new ModuleRegistry.Entry(module, ModuleRegistry.State.DISABLED, null);
		if (!section.valid()) return new ModuleRegistry.Entry(module, ModuleRegistry.State.FAILED, "invalid");
		module.enable((S) section.settings());
		return new ModuleRegistry.Entry(module, ModuleRegistry.State.ENABLED, null);
	}

	private static String itemEdit(ConfigStore store, Identifier id, ItemRule rule) {
		return store.edit("item-manager", section -> ItemManagerSettings.edits(section, id, rule));
	}

	private List<String> files() throws IOException {
		try (Stream<Path> files = Files.walk(config)) {
			return files.filter(Files::isRegularFile).map(path -> config.relativize(path).toString()).sorted().toList();
		}
	}

	@Test
	void freshInstallWritesOnlyTheCombinedFile() throws Exception {
		start();
		assertEquals(List.of("sphinx-kit/sphinx-kit.toml"), files());
		assertTrue(Files.readString(file()).startsWith("[locksmith]\nenabled = true\n"));
		assertEquals(new LocksmithSettings(100), locksmith.current);
		start();
		assertEquals(List.of("sphinx-kit/sphinx-kit.toml"), files());
	}

	@Test
	void upgradeBacksUpTheSwitchesAndLeavesSourcesUntouched() throws Exception {
		String switches = "# my switches\r\n[modules]\r\nlocksmith = true\r\nsentinel = false\r\ndensity = true\r\n";
		write("sphinx-kit/sphinx-kit.toml", switches);
		write("sphinx-kit/locksmith.toml", "[shops]\ndefault_spawn_radius = 12\n");
		write("are-you-dense.toml", "[ores]\n\"minecraft:diamond_ore\" = 0.5\n");
		write("sphinx-kit/sphinx-kit.toml.switches.bak", "someone else's backup\n");
		ConfigStore store = start();

		assertEquals(switches, Files.readString(config.resolve("sphinx-kit/sphinx-kit.toml.switches-1.bak")));
		assertEquals("someone else's backup\n", Files.readString(config.resolve("sphinx-kit/sphinx-kit.toml.switches.bak")));
		assertEquals("[shops]\ndefault_spawn_radius = 12\n", Files.readString(config.resolve("sphinx-kit/locksmith.toml")));
		assertEquals("[ores]\n\"minecraft:diamond_ore\" = 0.5\n", Files.readString(config.resolve("are-you-dense.toml")));
		assertEquals(new LocksmithSettings(12), locksmith.current);
		assertNull(sentinel.current, "switched off");
		assertEquals(Map.of("locksmith", true, "sentinel", false, "density", true, "item-manager", true, "towns", true), store.savedSwitches());
		assertFalse(Files.exists(config.resolve("sphinx-kit/sphinx-kit.toml.tmp")));
	}

	@Test
	void laterStartsReadOnlyTheCombinedFileAndKeepEditsOverStaleSources() throws Exception {
		write("sphinx-kit/density.toml", "[ores]\n\"minecraft:diamond_ore\" = 0.5\n\"minecraft:coal_ore\" = 2.0\n");
		write("sphinx-kit/locksmith.toml", "[shops]\ndefault_spawn_radius = 12\n");
		start();
		String text = Files.readString(file());
		Files.writeString(file(), text.replace("\"minecraft:coal_ore\" = 2.0\n", "").replace("default_spawn_radius = 12", "default_spawn_radius = 30"));
		Files.writeString(config.resolve("sphinx-kit/locksmith.toml"), "[shops]\ndefault_spawn_radius = 99\n");
		for (int restart = 0; restart < 2; restart++) {
			start();
			assertEquals(new LocksmithSettings(30), locksmith.current);
			assertEquals(Map.of(Identifier.parse("minecraft:diamond_ore"), 0.5), density.current.overrides());
		}
		assertEquals("[shops]\ndefault_spawn_radius = 99\n", Files.readString(config.resolve("sphinx-kit/locksmith.toml")));
		assertEquals(List.of("sphinx-kit/density.toml", "sphinx-kit/locksmith.toml", "sphinx-kit/sphinx-kit.toml"), files());
	}

	@Test
	void interruptedUpgradeIsRetriedWithTheSameBackup() throws Exception {
		String switches = "[modules]\nlocksmith = false\n";
		write("sphinx-kit/sphinx-kit.toml", switches);
		write("sphinx-kit/sphinx-kit.toml.tmp", "stale half-written file");
		io.failReplace = true;
		IllegalStateException failure = assertThrows(IllegalStateException.class, this::start);
		assertTrue(failure.getMessage().contains("starting again retries the setup"), failure.getMessage());
		assertEquals(switches, Files.readString(file()));
		assertEquals(List.of("sphinx-kit/sphinx-kit.toml", "sphinx-kit/sphinx-kit.toml.switches.bak"), files());

		io.failReplace = false;
		start();
		assertEquals(List.of("sphinx-kit/sphinx-kit.toml", "sphinx-kit/sphinx-kit.toml.switches.bak"), files());
		assertEquals(switches, Files.readString(config.resolve("sphinx-kit/sphinx-kit.toml.switches.bak")));
		assertEquals(SkConfig.Layout.COMBINED, SkConfig.parse(Files.readString(file()), TestModules.ALL).layout());
	}

	@Test
	void invalidSourcesAndUnreadableRootsStopStartupWithoutWriting() throws Exception {
		write("sphinx-kit/sphinx-kit.toml", "[modules]\nlocksmith = maybe\n");
		IllegalStateException malformed = assertThrows(IllegalStateException.class, this::start);
		assertEquals("Sphinx Kit cannot start: config/sphinx-kit/sphinx-kit.toml · line 2, column 13: Invalid TOML. Fix the file and start the server again. Nothing was changed.",
				malformed.getMessage());
		write("sphinx-kit/sphinx-kit.toml", "[modules]\nlocksmith = true\n");
		write("sentinel.toml", "[discord]\ntoken = \"fake-secret-token\"\nguild_id = \"fake-secret-token\"\n");
		IllegalStateException invalid = assertThrows(IllegalStateException.class, this::start);
		assertTrue(invalid.getMessage().contains("config/sentinel.toml · line 3, column 12: Sentinel · discord.guild_id"), invalid.getMessage());
		assertFalse(invalid.getMessage().contains("fake-secret-token"));
		assertEquals(List.of("sentinel.toml", "sphinx-kit/sphinx-kit.toml"), files());
	}

	@Test
	void editsChangeOnlyTheirKeysAndKeepCommentsAndManualChanges() throws Exception {
		ConfigStore store = start();
		String original = Files.readString(file());
		String annotated = "# Server settings, see README\n" + original.replace("[density.ores]\n", "[density.ores]\n# none yet\n")
				.replace("default_spawn_radius = 100", "default_spawn_radius = 64 # not reloaded yet")
				.replace("[sentinel]\nenabled = true", "[sentinel]\nenabled = false # pending restart");
		Files.writeString(file(), annotated);

		assertNull(itemEdit(store, Identifier.parse("minecraft:elytra"), new ItemRule(1.0, 1.0, OptionalInt.of(1), true, Map.of())));
		assertNull(store.edit("sentinel", section -> List.of(new TomlEdit.Put(List.of("sentinel", "whitelist"), "channel_id", "223456789012345678"))));
		String edited = Files.readString(file());
		assertEquals(annotated.replace("\nchannel_id = \"\"", "\nchannel_id = \"223456789012345678\"")
				.replace("\n[towns]", "\n[item-manager.items.\"minecraft:elytra\"]\nlimit = 1\n\n[towns]"), edited);
		assertEquals(1, items.current.rule(Identifier.parse("minecraft:elytra")).limit().getAsInt());
		assertEquals("223456789012345678", sentinel.current.whitelist.channelId);
		assertEquals(new LocksmithSettings(100), locksmith.current, "the manual edit waits for a reload");
		assertEquals(2, io.counts.get("replace sphinx-kit.toml"), "one replacement per edit");

		ObjectNode before = TomlFiles.parse(annotated);
		ObjectNode after = TomlFiles.parse(edited);
		for (String unrelated : List.of("locksmith", "density")) assertEquals(before.get(unrelated), after.get(unrelated));
		assertEquals(before.at("/sentinel/bans"), after.at("/sentinel/bans"));
	}

	@Test
	void editsRefuseWhenTheModulesTableChangedOnDisk() throws Exception {
		ConfigStore store = start();
		String changed = Files.readString(file()).replace("[density.ores]\n", "[density.ores]\n\"minecraft:coal_ore\" = 3.0\n");
		Files.writeString(file(), changed);
		String error = store.edit("density", section -> DensitySettings.edits(section, OreDensityConfig.empty()));
		assertEquals("the are-you-dense (ayd) settings in config/sphinx-kit/sphinx-kit.toml changed since they were applied; run /sphinx-kit reload first", error);
		assertEquals(changed, Files.readString(file()));

		Files.writeString(file(), changed + "[broken\n");
		assertTrue(store.edit("density", section -> List.of()).contains("has errors"));
		assertEquals(changed + "[broken\n", Files.readString(file()));
	}

	@Test
	void failedSaveKeepsDiskAndMemory() throws Exception {
		ConfigStore store = start();
		String before = Files.readString(file());
		io.failReplace = true;
		String error = itemEdit(store, Identifier.parse("minecraft:diamond"), new ItemRule(2.0, 1.0, OptionalInt.empty(), true, Map.of()));
		assertEquals("could not save config/sphinx-kit/sphinx-kit.toml: simulated failed move", error);
		assertEquals(before, Files.readString(file()));
		assertEquals(ItemManagerSettings.DEFAULT, items.current);
		assertEquals(List.of(), items.applied);
		assertEquals(List.of("sphinx-kit/sphinx-kit.toml"), files());
		io.failReplace = false;
		assertNull(itemEdit(store, Identifier.parse("minecraft:diamond"), new ItemRule(2.0, 1.0, OptionalInt.empty(), true, Map.of())));
	}

	@Test
	void reloadKeepsAnInvalidModuleAndAppliesTheRest() throws Exception {
		ConfigStore store = start();
		Files.writeString(file(), Files.readString(file()).replace("default_spawn_radius = 100", "default_spawn_radius = -5")
				.replace("count_shulker_contents = true", "count_shulker_contents = false"));
		io.counts.clear();
		List<String> lines = store.reloadAll();
		assertEquals(Map.of("read sphinx-kit.toml", 1), io.counts);
		assertEquals("locksmith: Locksmith · locksmith.default_spawn_radius must be a whole number of at least 0. Kept the previous settings.", lines.get(1));
		assertEquals("item-manager: ok", lines.get(4));
		assertEquals(new LocksmithSettings(100), locksmith.current);
		assertFalse(items.current.countShulkers());
		assertEquals(List.of("locksmith"), List.copyOf(store.failures().keySet()));

		Files.writeString(file(), Files.readString(file()).replace("default_spawn_radius = -5", "default_spawn_radius = 7"));
		store.reloadAll();
		assertEquals(new LocksmithSettings(7), locksmith.current);
		assertEquals(Map.of(), store.failures());
	}

	@Test
	void unreadableOrMissingFileOnReloadChangesNothing() throws Exception {
		ConfigStore store = start();
		String valid = Files.readString(file());
		Files.writeString(file(), valid.replace("default_spawn_radius = 100", "default_spawn_radius = 5") + "\n[sentinel.bans\n");
		assertEquals(List.of("config/sphinx-kit/sphinx-kit.toml · line " + (valid.lines().count() + 2) + ", column 15: Invalid TOML.", "No settings were applied."),
				store.reloadAll());
		Files.delete(file());
		assertEquals(List.of("config/sphinx-kit/sphinx-kit.toml: Could not read the file: the file does not exist.", "No settings were applied."), store.reloadAll());
		assertFalse(Files.exists(file()), "a reload never recreates the file");
		assertEquals(new LocksmithSettings(100), locksmith.current);
		assertEquals(List.of(), locksmith.applied);
		assertTrue(store.failures().containsKey(""));
	}

	@Test
	void switchChangesWaitForARestart() throws Exception {
		ConfigStore store = start();
		Files.writeString(file(), Files.readString(file()).replace("[density]\nenabled = true", "[density]\nenabled = false"));
		store.reloadAll();
		assertFalse(store.savedSwitches().get("density"));
		assertEquals("enabled (disabled after restart)", store.describe(new ModuleRegistry.Entry(density, ModuleRegistry.State.ENABLED, null)));
		assertNotNull(density.current, "still running");
	}

	@Test
	void concurrentEditsAndReloadsLoseNothing() throws Exception {
		ConfigStore store = start();
		int writers = 8;
		int editsEach = 10;
		ExecutorService pool = Executors.newFixedThreadPool(writers + 1);
		CountDownLatch go = new CountDownLatch(1);
		List<Future<?>> work = new ArrayList<>();
		for (int w = 0; w < writers; w++) {
			int writer = w;
			work.add(pool.submit(() -> {
				go.await();
				for (int i = 0; i < editsEach; i++) {
					Identifier id = Identifier.parse("minecraft:item_" + writer + "_" + i);
					String error = itemEdit(store, id, new ItemRule(1.0, 1.0, OptionalInt.of(writer * 100 + i), true, Map.of()));
					if (error != null) throw new AssertionError(error);
				}
				return null;
			}));
		}
		work.add(pool.submit(() -> {
			go.await();
			for (int i = 0; i < 20; i++) store.reloadAll();
			return null;
		}));
		go.countDown();
		for (Future<?> future : work) future.get();
		pool.shutdown();

		ItemManagerSettings saved = (ItemManagerSettings) TestModules.section("item-manager", Files.readString(file())).settings();
		assertEquals(writers * editsEach, saved.rules().size());
		assertEquals(saved, items.current, "the running settings match the file");
		assertEquals(List.of("sphinx-kit/sphinx-kit.toml"), files());
	}

	@Test
	void multilineMessagesSurviveEdits() throws Exception {
		write("sphinx-kit/sentinel.toml", LegacyImportTest.SENTINEL);
		ConfigStore store = start();
		String message = sentinel.current.bans.logMessage;
		assertNull(store.edit("sentinel", section -> List.of(new TomlEdit.Put(List.of("sentinel", "bans"), "banned_role_id", "423456789012345678"))));
		start();
		assertEquals(message, sentinel.current.bans.logMessage);
		assertEquals("Banned until {ends}.", sentinel.current.bans.kickMessage);
		assertEquals("423456789012345678", sentinel.current.bans.bannedRoleId);
		assertEquals("fake-token-for-tests", sentinel.current.discord.token);
	}

	@Test
	void steadyStateEditReadsTwiceAndReplacesOnce() throws Exception {
		ConfigStore store = start();
		assertNull(store.edit("density", section -> DensitySettings.edits(section,
				OreDensityConfig.empty().withFamily(List.of(Identifier.parse("minecraft:diamond_ore")), 0.5))));
		assertEquals(Map.of("read sphinx-kit.toml", 2, "write sphinx-kit.toml.tmp", 1, "read sphinx-kit.toml.tmp", 1, "replace sphinx-kit.toml", 1), io.counts);
	}
}
