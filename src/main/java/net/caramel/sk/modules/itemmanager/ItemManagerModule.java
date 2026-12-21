package net.caramel.sk.modules.itemmanager;

import net.caramel.sk.core.ConfigStore;
import net.caramel.sk.core.ItemAllowance;
import net.caramel.sk.core.SettingsFormat;
import net.caramel.sk.core.SkModule;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/** Per-item loot rates and chances, survival inventory limits and enchanting rules, and item categories kept on death. */
public final class ItemManagerModule implements SkModule<ItemManagerSettings> {
	public static final Logger LOGGER = LoggerFactory.getLogger("sphinx-kit/item-manager");

	/** The settings as last saved or reloaded. Changed only under the settings lock. */
	private static volatile ItemManagerSettings saved = ItemManagerSettings.DEFAULT;
	private static volatile MinecraftServer server;

	/** The settings gameplay uses. Null while the module is off, so every hook passes through. Written on the server thread. */
	private static volatile ItemManagerSettings active;
	private static volatile boolean limited;
	private static volatile ItemManagerSettings lootSettings;

	private static volatile Map<Identifier, Double> lootChances = Map.of();

	/** The chance of every item whose chance is not 1. */
	static Map<Identifier, Double> lootChances() {
		return lootChances;
	}

	/** Null when no loot rates change, even if other rules are active. */
	static ItemManagerSettings lootSettings() {
		return lootSettings;
	}

	/** The active settings, or null when Item Manager is off. */
	public static ItemManagerSettings settings() {
		return active;
	}

	/** True when Item Manager is on and some item has a limit. */
	public static boolean limitsApply() {
		return limited;
	}

	@Override
	public String id() {
		return "item-manager";
	}

	@Override
	public String name() {
		return "Item Manager";
	}

	@Override
	public SettingsFormat<ItemManagerSettings> format() {
		return ItemManagerSettings.FORMAT;
	}

	@Override
	public void enable(ItemManagerSettings settings) {
		saved = settings;
		publish(settings);
		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> ItemManagerCommands.register(dispatcher));
		ServerLifecycleEvents.SERVER_STARTED.register(started -> {
			server = started;
			List<Identifier> unknown = unknownItems(active);
			if (!unknown.isEmpty()) LOGGER.warn("Item Manager has rules for unregistered items, which apply to nothing: {}", unknown);
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> server = null);
		ServerPlayerEvents.COPY_FROM.register(DeathProtection::restore);
		ItemAllowance.install(ItemLimits::allowedUnits);
	}

	/** Publishes on the server thread. A reload's task publishes whatever is saved when it runs, never an older read. */
	@Override
	public void apply(ItemManagerSettings settings) {
		saved = settings;
		MinecraftServer running = server;
		if (running == null || running.isSameThread()) publish(settings);
		else running.execute(() -> publish(saved));
	}

	@Override
	public String reloaded() {
		List<Identifier> unknown = unknownItems(saved);
		return unknown.isEmpty() ? "ok" : "ok, rules for unregistered items apply to nothing: " + unknown;
	}

	@Override
	public List<String> status() {
		ItemManagerSettings current = active;
		List<String> lines = new ArrayList<>();
		if (current == null) return lines;
		long rates = current.rules().values().stream().filter(rule -> rule.rate() != 1.0).count();
		long chances = current.rules().values().stream().filter(rule -> rule.chance() != 1.0).count();
		long limits = current.rules().values().stream().filter(rule -> rule.limit().isPresent()).count();
		long blocked = current.rules().values().stream().filter(rule -> !rule.enchant()).count();
		lines.add("item rules: " + current.rules().size() + " (rates " + rates + ", chances " + chances + ", limits " + limits + ", enchanting blocked " + blocked + ")");
		lines.add("count bundle contents: " + current.countBundles() + ", count shulker contents: " + current.countShulkers());
		String kept = Arrays.stream(ItemCategory.values()).filter(current.protectedCategories()::contains)
				.map(ItemCategory::id).collect(Collectors.joining(", "));
		lines.add("kept on death: " + (kept.isEmpty() ? "none" : kept));
		List<Identifier> unknown = unknownItems(current);
		if (!unknown.isEmpty()) lines.add("rules for unregistered items: " + unknown);
		return lines;
	}

	/**
	 * Saves {@code change} to the rule for {@code id} in the settings file and publishes it. Runs on the server
	 * thread. Returns null on success, or why nothing changed.
	 */
	static String edit(Identifier id, UnaryOperator<ItemRule> change) {
		return ConfigStore.current().edit("item-manager", section -> ItemManagerSettings.edits(section, id, change.apply(saved.rule(id))));
	}

	/** Saves whether players keep {@code category} on death. Runs on the server thread and returns like {@link #edit}. */
	static String protect(ItemCategory category, boolean enabled) {
		return ConfigStore.current().edit("item-manager", section -> List.of(ItemManagerSettings.protectEdit(category, enabled)));
	}

	static void publish(ItemManagerSettings settings) {
		active = settings;
		limited = settings.hasLimits();
		lootSettings = settings.rules().values().stream().anyMatch(rule -> rule.rate() != 1.0) ? settings : null;
		lootChances = settings.rules().entrySet().stream().filter(entry -> entry.getValue().chance() != 1.0)
				.collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, entry -> entry.getValue().chance()));
		MinecraftServer running = server;
		if (running != null) EnchantRules.refreshOpenMenus(running);
	}

	private static List<Identifier> unknownItems(ItemManagerSettings settings) {
		if (settings == null) return List.of();
		return settings.rules().keySet().stream().filter(id -> !BuiltInRegistries.ITEM.containsKey(id)).toList();
	}
}
