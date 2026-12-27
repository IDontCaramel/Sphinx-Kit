package net.caramel.sk.modules.itemmanager;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

/** Enchanting restrictions at enchanting tables and anvils, decided by the target item's rule. */
public final class EnchantRules {
	/** Implemented by the enchanting menu mixin, to reach the menu's item slots. */
	public interface EnchantingSlots {
		net.minecraft.world.Container sk$enchantSlots();
	}

	private EnchantRules() {
	}

	private static ItemRule rule(ItemStack target) {
		ItemManagerSettings settings = ItemManagerModule.settings();
		if (settings == null || target.isEmpty() || settings.rules().isEmpty()) return ItemRule.DEFAULT;
		return settings.rule(BuiltInRegistries.ITEM.getKey(target.getItem()));
	}

	/** True when the target's rule forbids enchanting it. */
	public static boolean blocked(ItemStack target) {
		return !rule(target).enchant();
	}

	/** True when the target's rule forbids enchanting it or limits some enchantment. */
	public static boolean restricted(ItemStack target) {
		return rule(target).restrictsEnchanting();
	}

	private static int maxLevel(ItemRule rule, Holder<Enchantment> enchantment) {
		return enchantment.unwrapKey().map(key -> rule.maxLevel(key.identifier())).orElse(rule.enchant() ? Integer.MAX_VALUE : 0);
	}

	/** The enchantments a table may roll for {@code target}, without the blocked ones so others take their place. */
	public static Stream<Holder<Enchantment>> rollable(ItemStack target, Stream<Holder<Enchantment>> enchantments) {
		ItemRule rule = rule(target);
		return rule.restrictsEnchanting() ? enchantments.filter(enchantment -> maxLevel(rule, enchantment) > 0) : enchantments;
	}

	/** Lowers rolled levels to the target's limits, in place. */
	public static List<EnchantmentInstance> capped(ItemStack target, List<EnchantmentInstance> rolled) {
		ItemRule rule = rule(target);
		if (rule.restrictsEnchanting()) {
			rolled.replaceAll(roll -> new EnchantmentInstance(roll.enchantment(), Math.min(roll.level(), maxLevel(rule, roll.enchantment()))));
		}
		return rolled;
	}

	private static Map<Holder<Enchantment>, Integer> levels(ItemEnchantments enchantments) {
		Map<Holder<Enchantment>, Integer> levels = new HashMap<>();
		for (Object2IntMap.Entry<Holder<Enchantment>> entry : enchantments.entrySet()) levels.put(entry.getKey(), entry.getIntValue());
		return levels;
	}

	/** True when {@code after} adds or raises a key to a level above its maximum. Levels already present are fine. */
	static <K> boolean exceeds(Map<K, Integer> before, Map<K, Integer> after, ToIntFunction<K> max) {
		return after.entrySet().stream().anyMatch(entry -> entry.getValue() > before.getOrDefault(entry.getKey(), 0)
				&& entry.getValue() > max.applyAsInt(entry.getKey()));
	}

	/** True when an anvil may not produce {@code result} from {@code target}. */
	public static boolean blocksAnvil(ItemStack target, ItemStack result) {
		ItemRule rule = rule(target);
		return !result.isEmpty() && rule.restrictsEnchanting()
				&& exceeds(levels(EnchantmentHelper.getEnchantmentsForCrafting(target)),
						levels(EnchantmentHelper.getEnchantmentsForCrafting(result)), enchantment -> maxLevel(rule, enchantment));
	}

	/** Recomputes open enchanting and anvil previews after a rule change. Runs on the server thread. */
	static void refreshOpenMenus(MinecraftServer server) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			AbstractContainerMenu menu = player.containerMenu;
			if (menu instanceof EnchantmentMenu enchanting) {
				enchanting.slotsChanged(((EnchantingSlots) enchanting).sk$enchantSlots());
			} else if (menu instanceof AnvilMenu anvil) {
				anvil.createResult();
				anvil.broadcastChanges();
			}
		}
	}
}
