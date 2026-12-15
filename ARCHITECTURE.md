# Sphinx Kit architecture

Sphinx Kit ships as one server-side Fabric mod for Minecraft 26.4. Players can join with a vanilla client. Server owners install one Sphinx Kit jar alongside Fabric API and choose which modules to enable.

This is the agreed target design. The original mods target Minecraft 26.3.

## One project, one release

Use one Gradle project at the workspace root, Java 25, one `fabric.mod.json`, and the mod ID `sphinx`. Keep the code under `src/main/java/net/caramel/sphinx/`.

| Component | Responsibility |
| --- | --- |
| `SphinxKit.java` | Read startup settings and initialize the selected modules in time for registry loading. |
| `core/ModuleRegistry.java` | List built-in modules by stable ID and report their state. |
| `core/SphinxConfig.java` | Read and validate toolkit settings. |
| `core/SphinxCommands.java` | Register toolkit administration commands. |
| `core/Permissions.java` | Apply permission nodes and vanilla defaults. |
| `modules/locksmith/` | Own player shops, transactions, chest access, regions, and the block placement mixin. |
| `modules/sentinel/` | Own Discord, account links, whitelist management, timed bans, and SQLite. |
| `modules/density/` | Own ore families, placement multipliers, and the registry loading mixin. |
| `modules/itemmanager/` | Own per-item loot rates, survival inventory limits, and enchanting rules. |

Use an explicit list of modules compiled into the jar. Each module owns its settings, commands, event handlers, persistent data, and cleanup. The core has no shop, Discord, or ore rules. A module can run with every other module disabled.

Keep mixin classes with their modules, in a `mixin` package inside each module. Declare each module's mixins in its own `src/main/resources/sphinx.<module>.mixins.json`, because Mixin reserves a config's whole package for mixin classes. A disabled module's mixins must pass through to vanilla behavior, subject to the existing shop protection rule below. Skipping command registration alone leaves mixin behavior active.

## Operator controls

The main file is `config/sphinx/sphinx.toml`. Module switches take effect at startup.

```toml
[modules]
locksmith = true
sentinel = true
density = true
item-manager = true
```

Keep module settings next to this file.

| File | Settings | Existing commands |
| --- | --- | --- |
| `locksmith.toml` | Shop settings. Saved regions belong to the world. | `/locksmith`, `/ls` |
| `sentinel.toml` | Discord, whitelist, and timed ban switches under `[features]`, plus their settings | `/sentinel reload`, `/sban`, Discord `/sentinel` |
| `density.toml` | Ore multipliers under `[ores]` | `/ayd` |
| `item-manager.toml` | Item rules and separate switches for counting bundle and shulker contents | `/im` |

`/sphinx` shows an overview. `/sphinx modules` lists module states. `/sphinx status` reports errors, connection state, and pending restarts without exposing secrets. `/sphinx reload` applies safe changes and keeps the last valid settings if validation fails. Ore changes require a restart and affect newly generated terrain.

Use `sphinx.admin`, `sphinx.locksmith.admin`, `sphinx.locksmith.sell`, `sphinx.sentinel.ban`, `sphinx.density.edit`, and `sphinx.itemmanager.edit` for the corresponding actions. Keep LuckPerms optional. Preserve vanilla access defaults and account for existing Sentinel grants and denials during upgrades.

## Data and failure handling

| Module | What must survive an upgrade or restart |
| --- | --- |
| Locksmith, formerly SafeSale | Keep the world data IDs `locksmith:shops` and `locksmith:regions` and the `locksmith` tag on prepared chests. Preserve ownership, inventory, and region settings. |
| Sentinel | Preserve `config/sentinel/sentinel.db`, linked accounts, and active bans. Import settings from `config/sentinel.toml`. Keep the `SENTINEL_TOKEN` override. |
| Density, formerly Are You Dense | Import `config/are-you-dense.toml`. Preserve ore family settings and the `are-you-dense:rate_scale` placement identifier. |
| Item Manager | Persist server-wide rules in `config/sphinx/item-manager.toml`. Leave existing player inventories and stored items intact when limits change. |

Import legacy settings only when the destination is absent. Leave the originals intact. Repeated starts must preserve subsequent edits. Avoid loading the standalone mods alongside Sphinx Kit.

A module that fails to start runs as if it were switched off, so a broken settings file never removes protection that the switched-off module keeps.

- When Locksmith is disabled, stop new shops and purchases. Keep existing shop inventories protected from non-owners. Never treat unreadable shop data as an empty shop list. If a shop or region file cannot be read or has a layout Locksmith never writes, stop the server before it saves, and keep records that a version cannot read unchanged on disk, with their chests still closed to non-owners.
- Keep Discord and database work off the server thread. Apply Minecraft state changes on the server thread. A Discord outage must leave local bans and other modules working.
- When Density is disabled, leave vanilla world generation untouched. Never regenerate existing chunks to apply a multiplier.
- [Item Manager](docs/item-manager-plan.md) scales new loot once. Check limits before players acquire items. Leave excess pickups at the source. Drop excess output from completed crafts, trades, and Locksmith purchases at the player's feet. Locksmith owns payment and stock changes.

## Adding a feature

Give the feature a stable ID and a package under `modules/`. Add it to the registry and startup configuration. Keep its commands, settings, and tests together with the feature in their respective source sets. Verify it works alone, alongside existing modules, and when disabled.

Introduce a shared service only when another module needs it. For example, future shop notifications could use an optional Discord integration. A purchase must still succeed when Discord is unavailable.
