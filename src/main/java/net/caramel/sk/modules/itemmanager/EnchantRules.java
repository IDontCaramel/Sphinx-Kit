package net.caramel.sk.modules.itemmanager;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.List;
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
		Reference2ObjectOpenHashMap<Item, ItemRule> rules = ItemManagerModule.enchantRules();
		if (rules == null || target.isEmpty()) return ItemRule.DEFAULT;
		return rules.getOrDefault(target.getItem(), ItemRule.DEFAULT);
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
		var key = enchantment.unwrapKey();
		return key.isPresent() ? rule.maxLevel(key.get().identifier()) : (rule.enchant() ? Integer.MAX_VALUE : 0);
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

	/** True when an anvil may not produce {@code result} from {@code target}. */
	public static boolean blocksAnvil(ItemStack target, ItemStack result) {
		if (result.isEmpty()) return false;
		ItemRule rule = rule(target);
		if (!rule.restrictsEnchanting()) return false;
		ItemEnchantments before = EnchantmentHelper.getEnchantmentsForCrafting(target);
		ItemEnchantments after = EnchantmentHelper.getEnchantmentsForCrafting(result);
		for (Object2IntMap.Entry<Holder<Enchantment>> entry : after.entrySet()) {
			int level = entry.getIntValue();
			if (level > before.getLevel(entry.getKey()) && level > maxLevel(rule, entry.getKey())) return true;
		}
		return false;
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
