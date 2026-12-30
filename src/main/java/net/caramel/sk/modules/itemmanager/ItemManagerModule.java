package net.caramel.sk.modules.itemmanager;

import it.unimi.dsi.fastutil.objects.Reference2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.caramel.sk.core.ConfigStore;
import net.caramel.sk.core.ItemAllowance;
import net.caramel.sk.core.SettingsFormat;
import net.caramel.sk.core.SkModule;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/** Per-item loot rates and chances, survival inventory limits and enchanting rules, and item categories reserved for their owner on death. */
public final class ItemManagerModule implements SkModule<ItemManagerSettings> {
	public static final Logger LOGGER = LoggerFactory.getLogger("sphinx-kit/item-manager");

	private static final AtomicInteger CHANCE_VERSION = new AtomicInteger();

	/** The settings as last saved or reloaded. Changed only under the settings lock. */
	private static volatile ItemManagerSettings saved = ItemManagerSettings.DEFAULT;
	private static volatile MinecraftServer server;

	/** The settings gameplay uses. Null while the module is off, so every hook passes through. Written on the server thread. */
	private static volatile ItemManagerSettings active;
	private static volatile boolean limited;
	private static volatile Reference2DoubleOpenHashMap<Item> lootRates;
	private static volatile LootChances.CompiledChances compiledLootChances;
	private static volatile Reference2ObjectOpenHashMap<Item, ItemRule> enchantRules;
	private static volatile ItemLimits.CapTable capTable = ItemLimits.CapTable.EMPTY;

	/** Null when no loot chances are configured. */
	static LootChances.CompiledChances compiledLootChances() {
		return compiledLootChances;
	}

	/** True when any item has a loot chance rule. */
	public static boolean hasLootChances() {
		return compiledLootChances != null;
	}

	/** O(1) item-identity map of non-1.0 loot rates, or null when no rate rules apply. */
	static Reference2DoubleOpenHashMap<Item> lootRates() {
		return lootRates;
	}

	/** O(1) item-identity map of enchanting-restricted rules, or null when none apply. */
	static Reference2ObjectOpenHashMap<Item, ItemRule> enchantRules() {
		return enchantRules;
	}

	/** True when any item restricts enchanting. */
	public static boolean hasEnchantRules() {
		return enchantRules != null;
	}

	/** Precomputed cap table for the active settings. */
	static ItemLimits.CapTable capTable() {
		return capTable;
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
		DeathProtection.init();
		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> {
			ItemManagerCommands.register(dispatcher);
			PickupCommands.register(dispatcher);
		});
		ServerLifecycleEvents.SERVER_STARTED.register(started -> {
			server = started;
			// Recompile item-identity tables once every mod has finished registering items.
			ItemLimits.refreshPrototypes();
			if (active != null) compile(active);
			List<Identifier> unknown = unknownItems(active);
			if (!unknown.isEmpty()) LOGGER.warn("Item Manager has rules for unregistered items, which apply to nothing: {}", unknown);
			List<Identifier> enchantments = unknownEnchantments(active);
			if (!enchantments.isEmpty()) LOGGER.warn("Item Manager has limits for unregistered enchantments, which apply to nothing: {}", enchantments);
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
			server = null;
			PickupGrants.clear();
		});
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
		List<Identifier> enchantments = unknownEnchantments(saved);
		return "ok" + (unknown.isEmpty() ? "" : ", rules for unregistered items apply to nothing: " + unknown)
				+ (enchantments.isEmpty() ? "" : ", limits for unregistered enchantments apply to nothing: " + enchantments);
	}

	@Override
	public List<String> status() {
		ItemManagerSettings current = active;
		List<String> lines = new ArrayList<>();
		if (current == null) return lines;
		long rates = current.rules().values().stream().filter(rule -> rule.rate() != 1.0).count();
		long chances = current.rules().values().stream().filter(ItemRule::hasChance).count();
		long limits = current.rules().values().stream().filter(rule -> rule.limit().isPresent()).count();
		long blocked = current.rules().values().stream().filter(rule -> !rule.enchant()).count();
		long capped = current.rules().values().stream().mapToLong(rule -> rule.maxLevels().size()).sum();
		lines.add("item rules: " + current.rules().size() + " (rates " + rates + ", chances " + chances + ", limits " + limits + ", enchanting blocked " + blocked + ", enchantment limits " + capped + ")");
		lines.add("count bundle contents: " + current.countBundles() + ", count shulker contents: " + current.countShulkers());
		String reserved = Arrays.stream(ItemCategory.values()).filter(current.protectedCategories()::contains)
				.map(ItemCategory::id).collect(Collectors.joining(", "));
		lines.add("death drops reserved for their owner: " + (reserved.isEmpty() ? "none" : reserved));
		List<Identifier> unknown = unknownItems(current);
		if (!unknown.isEmpty()) lines.add("rules for unregistered items: " + unknown);
		List<Identifier> enchantments = unknownEnchantments(current);
		if (!enchantments.isEmpty()) lines.add("limits for unregistered enchantments: " + enchantments);
		return lines;
	}

	/**
	 * Saves {@code change} to the rule for {@code id} in the settings file and publishes it. Runs on the server
	 * thread. Returns null on success, or why nothing changed.
	 */
	static String edit(Identifier id, UnaryOperator<ItemRule> change) {
		return ConfigStore.current().edit("item-manager", section -> ItemManagerSettings.edits(section, id, change.apply(saved.rule(id))));
	}

	/** Removes every item rule. Runs on the server thread and returns like {@link #edit}. */
	static String resetAll() {
		return ConfigStore.current().edit("item-manager", ItemManagerSettings::resetEdits);
	}

	/** Saves whether death drops in {@code category} are reserved for their owner. Runs on the server thread and returns like {@link #edit}. */
	static String protect(ItemCategory category, boolean enabled) {
		return ConfigStore.current().edit("item-manager", section -> List.of(ItemManagerSettings.protectEdit(category, enabled)));
	}

	static void publish(ItemManagerSettings settings) {
		compile(settings);
		MinecraftServer running = server;
		if (running != null) EnchantRules.refreshOpenMenus(running);
	}

	private static void compile(ItemManagerSettings settings) {
		Reference2DoubleOpenHashMap<Item> rates = null;
		Reference2ObjectOpenHashMap<Item, ItemRule> enchants = null;
		Map<Identifier, ItemRule> chances = null;
		for (Map.Entry<Identifier, ItemRule> entry : settings.rules().entrySet()) {
			Identifier id = entry.getKey();
			ItemRule rule = entry.getValue();
			Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
			if (rule.rate() != 1.0 && item != null) {
				if (rates == null) {
					rates = new Reference2DoubleOpenHashMap<>();
					rates.defaultReturnValue(1.0);
				}
				rates.put(item, rule.rate());
			}
			if (rule.restrictsEnchanting() && item != null) {
				if (enchants == null) enchants = new Reference2ObjectOpenHashMap<>();
				enchants.put(item, rule);
			}
			if (rule.hasChance()) {
				if (chances == null) chances = new java.util.LinkedHashMap<>();
				chances.put(id, rule);
			}
		}
		ItemLimits.CapTable caps = ItemLimits.CapTable.build(settings);
		Map<Identifier, ItemRule> immutableChances = chances == null ? Map.of() : Map.copyOf(chances);
		LootChances.CompiledChances compiled = immutableChances.isEmpty() ? null
				: LootChances.CompiledChances.build(CHANCE_VERSION.incrementAndGet(), immutableChances);

		capTable = caps;
		lootRates = rates;
		compiledLootChances = compiled;
		enchantRules = enchants;
		active = settings;
		limited = !caps.isEmpty();
	}

	/** Enchantments come from data packs, so none are known until the server has started. */
	private static List<Identifier> unknownEnchantments(ItemManagerSettings settings) {
		MinecraftServer running = server;
		if (settings == null || running == null) return List.of();
		var registry = running.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
		return settings.rules().values().stream().flatMap(rule -> rule.maxLevels().keySet().stream())
				.distinct().filter(id -> !registry.containsKey(id)).toList();
	}

	private static List<Identifier> unknownItems(ItemManagerSettings settings) {
		if (settings == null) return List.of();
		return settings.rules().keySet().stream().filter(id -> !BuiltInRegistries.ITEM.containsKey(id)).toList();
	}
}
