package net.caramel.sk.core;

import net.fabricmc.fabric.api.permission.v1.PermissionContextOwner;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.resources.Identifier;
import net.minecraft.server.permissions.PermissionLevel;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PermissionsTest {
	private static final Identifier NEW_BAN = Identifier.fromNamespaceAndPath("sphinx-kit", "sentinel.ban");
	private static final Identifier OLD_BAN = Identifier.fromNamespaceAndPath("sentinel", "command.sban");

	/** A player with an operator level and nodes set by a permissions mod. */
	private record Player(int level, Map<Identifier, Boolean> nodes) implements PermissionContextOwner {
		@Override
		public TriState checkPermission(Identifier node) {
			Boolean value = nodes.get(node);
			return value == null ? TriState.DEFAULT : TriState.of(value);
		}

		@Override
		public boolean checkPermission(Identifier node, PermissionLevel required) {
			TriState explicit = checkPermission(node);
			return explicit != TriState.DEFAULT ? explicit.get() : level >= required.id();
		}
	}

	@Test
	void operatorLevelAppliesWithoutNodes() {
		assertTrue(Permissions.SENTINEL_BAN.check(new Player(3, Map.of())));
		assertFalse(Permissions.SENTINEL_BAN.check(new Player(2, Map.of())));
		assertTrue(Permissions.LOCKSMITH_SELL.check(new Player(0, Map.of())));
		assertFalse(Permissions.LOCKSMITH_ADMIN.check(new Player(1, Map.of())));
	}

	@Test
	void oldSentinelGrantsAndDenialsStillApply() {
		assertTrue(Permissions.SENTINEL_BAN.check(new Player(0, Map.of(OLD_BAN, true))));
		assertFalse(Permissions.SENTINEL_BAN.check(new Player(4, Map.of(OLD_BAN, false))));
	}

	@Test
	void newNodeWinsOverOldNode() {
		assertFalse(Permissions.SENTINEL_BAN.check(new Player(4, Map.of(OLD_BAN, true, NEW_BAN, false))));
		assertTrue(Permissions.SENTINEL_BAN.check(new Player(0, Map.of(OLD_BAN, false, NEW_BAN, true))));
	}

	@Test
	void previousToolkitNodesKeepGrantsAndDenials() {
		Identifier previous = Identifier.fromNamespaceAndPath("sphinx", "sentinel.ban");
		assertTrue(Permissions.SENTINEL_BAN.check(new Player(0, Map.of(previous, true))));
		assertFalse(Permissions.SENTINEL_BAN.check(new Player(4, Map.of(previous, false))));
		assertTrue(Permissions.SENTINEL_BAN.check(new Player(0, Map.of(previous, false, NEW_BAN, true))));
	}

	@Test
	void configuredLevelReplacesDefault() {
		assertTrue(Permissions.SENTINEL_BAN.check(new Player(1, Map.of()), 1));
		assertFalse(Permissions.SENTINEL_BAN.check(new Player(3, Map.of()), 4));
	}

	@Test
	void nodeNamesMatchTheDocumentedNodes() {
		assertEquals("sphinx-kit.admin", Permissions.ADMIN.nodeName());
		assertEquals("sphinx-kit.locksmith.admin", Permissions.LOCKSMITH_ADMIN.nodeName());
		assertEquals("sphinx-kit.locksmith.sell", Permissions.LOCKSMITH_SELL.nodeName());
		assertEquals("sphinx-kit.sentinel.ban", Permissions.SENTINEL_BAN.nodeName());
		assertEquals("sphinx-kit.density.edit", Permissions.DENSITY_EDIT.nodeName());
		assertEquals("sphinx-kit.itemmanager.edit", Permissions.ITEMMANAGER_EDIT.nodeName());
		assertEquals("sphinx-kit.towns.admin", Permissions.TOWNS_ADMIN.nodeName());
		assertEquals("sphinx-kit.lockout.admin", Permissions.LOCKOUT_ADMIN.nodeName());
		assertEquals("sphinx-kit.soulbook.admin", Permissions.SOULBOOK_ADMIN.nodeName());
		assertEquals("sphinx-kit.totem.edit", Permissions.TOTEM_EDIT.nodeName());
	}

	@Test
	void itemManagerEditFollowsDensity() {
		Identifier node = Identifier.fromNamespaceAndPath("sphinx-kit", "itemmanager.edit");
		assertTrue(Permissions.ITEMMANAGER_EDIT.check(new Player(2, Map.of())));
		assertFalse(Permissions.ITEMMANAGER_EDIT.check(new Player(1, Map.of())));
		assertTrue(Permissions.ITEMMANAGER_EDIT.check(new Player(0, Map.of(node, true))));
		assertFalse(Permissions.ITEMMANAGER_EDIT.check(new Player(4, Map.of(node, false))));
	}
}
