package net.caramel.sk.core;

import net.fabricmc.fabric.api.permission.v1.PermissionContextOwner;
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.resources.Identifier;
import net.minecraft.server.permissions.PermissionLevel;

import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

/**
 * Permission nodes for Sphinx Kit. A permissions mod such as LuckPerms decides when it sets the node.
 * Otherwise an older node that was explicitly granted or denied decides, and then the operator level.
 */
public enum Permissions {
	ADMIN("admin", null, 4),
	LOCKSMITH_ADMIN("locksmith.admin", null, 2),
	LOCKSMITH_SELL("locksmith.sell", null, 0),
	SENTINEL_BAN("sentinel.ban", Identifier.fromNamespaceAndPath("sentinel", "command.sban"), 3),
	DENSITY_EDIT("density.edit", null, 2),
	ITEMMANAGER_EDIT("itemmanager.edit", null, 2),
	TOWNS_ADMIN("towns.admin", null, 2),
	LOCKOUT_ADMIN("lockout.admin", null, 2),
	SOULBOOK_ADMIN("soulbook.admin", null, 2),
	TOTEM_EDIT("totem.edit", null, 2);

	/** Sentinel's {@code /sentinel reload} node, honored for {@link #ADMIN} checks on that command. */
	public static final Identifier LEGACY_SENTINEL_RELOAD = Identifier.fromNamespaceAndPath("sentinel", "command.reload");

	private final Identifier node;
	private final Identifier previousNode;
	private final Identifier legacy;
	private final int defaultLevel;

	Permissions(String path, Identifier legacy, int defaultLevel) {
		this.node = Identifier.fromNamespaceAndPath("sphinx-kit", path);
		this.previousNode = Identifier.fromNamespaceAndPath("sphinx", path);
		this.legacy = legacy;
		this.defaultLevel = defaultLevel;
	}

	/** The node as permission mods show it, for example {@code sphinx-kit.locksmith.sell}. */
	public String nodeName() {
		return node.getNamespace() + "." + node.getPath();
	}

	public boolean check(PermissionContextOwner owner) {
		return check(owner, legacy, defaultLevel);
	}

	/** Checks with a configured operator level in place of the default one. */
	public boolean check(PermissionContextOwner owner, int level) {
		return check(owner, legacy, level);
	}

	/** Checks with a different legacy node and operator level, for settings that move the default. */
	public boolean check(PermissionContextOwner owner, Identifier legacyNode, int level) {
		TriState explicit = owner.checkPermission(node);
		if (explicit != TriState.DEFAULT) return explicit.get();
		// Honor explicit grants and denials from before the toolkit rename.
		TriState previous = owner.checkPermission(previousNode);
		if (previous != TriState.DEFAULT) return previous.get();
		if (legacyNode != null) {
			TriState old = owner.checkPermission(legacyNode);
			if (old != TriState.DEFAULT) return old.get();
		}
		return owner.checkPermission(node, PermissionLevel.byId(level));
	}

	/** For {@code requires} on commands. Fabric only accepts predicates built by its permission API there. */
	public <T extends PermissionContextOwner> Predicate<T> require() {
		return PermissionPredicates.custom(this::check, false);
	}

	/** Like {@link #require()}, with a configured operator level and a switch that hides the command. */
	public <T extends PermissionContextOwner> Predicate<T> require(BooleanSupplier available, IntSupplier level) {
		return PermissionPredicates.custom(context -> available.getAsBoolean() && check(context, level.getAsInt()), false);
	}

	/** Like {@link #require()}, with a different legacy node and a configured operator level. */
	public <T extends PermissionContextOwner> Predicate<T> require(Identifier legacyNode, IntSupplier level) {
		return PermissionPredicates.custom(context -> check(context, legacyNode, level.getAsInt()), false);
	}
}
