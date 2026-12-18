package net.caramel.sphinx.modules.itemmanager;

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
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.HashMap;
import java.util.Map;

/** Enchanting restrictions at enchanting tables and anvils, decided by the target item's rule. */
public final class EnchantRules {
	/** Implemented by the enchanting menu mixin, to reach the menu's item slots. */
	public interface EnchantingSlots {
		net.minecraft.world.Container sphinx$enchantSlots();
	}

	private EnchantRules() {
	}

	/** True when the target's rule forbids enchanting it. */
	public static boolean blocked(ItemStack target) {
		ItemManagerSettings settings = ItemManagerModule.settings();
		if (settings == null || target.isEmpty() || settings.rules().isEmpty()) return false;
		return !settings.rule(BuiltInRegistries.ITEM.getKey(target.getItem())).enchant();
	}

	/** True when {@code result} has an enchantment that {@code target} lacks, or a higher level of one. */
	public static boolean addsEnchantments(ItemStack target, ItemStack result) {
		return adds(levels(EnchantmentHelper.getEnchantmentsForCrafting(target)), levels(EnchantmentHelper.getEnchantmentsForCrafting(result)));
	}

	private static Map<Holder<Enchantment>, Integer> levels(ItemEnchantments enchantments) {
		Map<Holder<Enchantment>, Integer> levels = new HashMap<>();
		for (Object2IntMap.Entry<Holder<Enchantment>> entry : enchantments.entrySet()) levels.put(entry.getKey(), entry.getIntValue());
		return levels;
	}

	/** True when {@code after} has a key that {@code before} lacks, or a higher level for one. */
	static <K> boolean adds(Map<K, Integer> before, Map<K, Integer> after) {
		return after.entrySet().stream().anyMatch(entry -> entry.getValue() > before.getOrDefault(entry.getKey(), 0));
	}

	/** True when an anvil may not produce {@code result} from {@code target}. */
	public static boolean blocksAnvil(ItemStack target, ItemStack result) {
		return !result.isEmpty() && blocked(target) && addsEnchantments(target, result);
	}

	/** Recomputes open enchanting and anvil previews after a rule change. Runs on the server thread. */
	static void refreshOpenMenus(MinecraftServer server) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			AbstractContainerMenu menu = player.containerMenu;
			if (menu instanceof EnchantmentMenu enchanting) {
				enchanting.slotsChanged(((EnchantingSlots) enchanting).sphinx$enchantSlots());
			} else if (menu instanceof AnvilMenu anvil) {
				anvil.createResult();
				anvil.broadcastChanges();
			}
		}
	}
}
