# Implement Item Manager for Sphinx Kit

Implement the complete Item Manager module in the Sphinx Kit workspace root. Read `AGENTS.md` if present, then `ARCHITECTURE.md` and [the full design and implementation plan](item-manager-plan.md) at `docs/item-manager-plan.md`. The plan contains the agreed behavior, proposed defaults, integration points, and acceptance checks. Work through implementation and verification in this session.

Start by inspecting the working tree and the current module, permission, config, shop, and test code. Preserve unrelated edits. Use the existing Java 25 project and server-side Fabric 26.4 jar. Keep vanilla clients compatible. Leave the standalone reference projects untouched.

Build IM-1 through IM-4 in order. Verify each unit against the actual 26.4 server and the project's existing tests. Keep item rules in `modules/itemmanager/`. Preserve Locksmith's ownership of payment and stock. Use the plan's proposed defaults where needed and document any decisions, including the supported rate range.

Deliver these commands exactly.

```text
/im rates <item> <float>
/im limit <item> <int>
/im limit <item> reset
/im enchant <item> <bool>
```

Scale new block drops, mob drops, fishing, and generated container loot once. Support zero, fractional rates, and increases above one. Protect existing possessions. Never apply rates to overflow.

Enforce caps on all survival gains. Count bundle and shulker contents with independent switches. Leave excess pickups on the ground or in their source container. Never delete existing items. For completed crafts, trades, and Locksmith purchases, deliver what fits and drop all excess at the player's feet, including the entire output when nothing fits. Charge once. Stop repeated crafting after its first overflow. Do not implement claims or reserved inventory.

Block new and upgraded enchantments at enchanting tables and anvils when disabled for the target. Preserve existing enchantments, repairs, and renames. Never charge for blocked actions.

Extend unit tests and the disposable server harness. Use only copies or generated fixtures and respect the existing EULA check. Run the release build and the plan's verification matrix. Update operator documentation. Keep changes local. Finish with the jar path, test evidence, decisions, and any checks you could not complete.
