# Sphinx Kit

Sphinx Kit is one server-side Fabric mod for Minecraft 26.4. It combines three mods:

| Module | Formerly | What it does |
| --- | --- | --- |
| `locksmith` | Locksmith (SafeSale) | Player shops in vanilla chests, with owner access, a buyer screen and shop regions |
| `sentinel` | Sentinel | Discord whitelisting, account links, timed bans with a Discord role |
| `density` | Are You Dense | Ore density multipliers for newly generated terrain |

Players join with an unmodified client. Each module can be switched off.

## Requirements

| Component | Version |
| --- | --- |
| Minecraft server | 26.4 |
| Fabric Loader | 0.20.1 or newer |
| Fabric API | 0.169.4+26.4 |
| Java | 25 or newer |
| LuckPerms (optional) | LuckPerms-Fabric 5.5.95 was tested |

## Install

1. Back up the server (see [Backups](#backups)).
2. Remove `locksmith`, `sentinel` and `are-you-dense` jars from `mods/`. Sphinx Kit refuses to start next to them.
3. Put `sphinx-kit-1.0.0.jar` and Fabric API in `mods/`.
4. Start the server. It writes `config/sphinx/sphinx.toml`, `locksmith.toml` and `sentinel.toml` for enabled modules. `density.toml` appears with the first `/ayd` edit or an import from Are You Dense.

The jar bundles JDA and Jackson TOML, relocated under `net.caramel.sphinx.shadow`, and the SQLite driver under its own `org.sqlite` package, which it needs to find its native library. Use `sphinx-kit-<version>.jar`. The `-slim` jar lacks these libraries and cannot run alone.

## Configure

All settings live in `config/sphinx/`.

`sphinx.toml` switches modules. Changes apply at the next restart. A module that cannot start, for example because its settings file is invalid, is reported as failed in `/sphinx modules` and the log, and runs as if switched off. A switched-off Locksmith still keeps shop chests closed to other players.

```toml
[modules]
locksmith = true
sentinel = true
density = true
```

| File | Settings | Applies |
| --- | --- | --- |
| `locksmith.toml` | `[shops] default_spawn_radius`: the spawn radius for worlds with no saved one | `/sphinx reload` |
| `sentinel.toml` | Discord token and IDs, whitelist replies, ban settings, operator levels, and `[features]` switches for `discord`, `whitelist` and `bans` | `/sentinel reload` or `/sphinx reload` |
| `density.toml` | `[ores]` multipliers from 0 to 10, keyed by block ID | Restart; affects newly generated chunks only |

The `SENTINEL_TOKEN` environment variable overrides the Discord token in `sentinel.toml`.

`/sphinx reload` re-reads every file. When a file is invalid, the module keeps its last valid settings and the command says why. An invalid `sphinx.toml` at startup stops the server with the reason in the log.

### What is stored where

| Data | Location |
| --- | --- |
| Shops and regions | World data `locksmith:shops` and `locksmith:regions` (`world/data/locksmith/*.dat`) |
| Prepared shop chests | A `locksmith` tag in the item's custom data |
| Linked accounts and Sentinel bans | `config/sentinel/sentinel.db` |
| Minecraft bans and whitelist | Vanilla `banned-players.json` and `whitelist.json` |

## Commands

| Command | Who | Description |
| --- | --- | --- |
| `/sphinx` | `sphinx.admin` | Version and module states |
| `/sphinx modules` | `sphinx.admin` | Each module's state, and changes waiting for a restart |
| `/sphinx status` | `sphinx.admin` | Errors, Discord connection, shop and ore counts, pending restarts. Never shows secrets |
| `/sphinx reload` | `sphinx.admin` | Re-read all settings |
| `/locksmith sell <amount> <item>`, `/ls ...` | `sphinx.locksmith.sell` | Turn the chest in your hand into a prepared shop chest |
| Rename a chest to `<amount> <item>` in an anvil | `sphinx.locksmith.sell` | Same, for example `10 diamond` |
| `/locksmith admin` | `sphinx.locksmith.admin` | Toggle opening any shop chest |
| `/locksmith region pos1`, `pos2`, `confirm <name>`, `list`, `delete <name>`, `preview [name]`, `enforce <true/false>`, `spawnradius <radius>` | `sphinx.locksmith.admin` | Shop regions |
| `/sban <player> <days> <reason>` | `sphinx.sentinel.ban` | Timed ban, posted to Discord with the banned role |
| `/sentinel reload` | `sphinx.admin` | Re-read `sentinel.toml` and reconnect to Discord |
| `/sentinel channel`, `role`, `settings` (Discord) | Manage Server or `discord_admin_role_ids` | Pick Sentinel's channels and roles from Discord |
| `/ayd set <block> <multiplier>`, `/ayd reset <block>`, `/ayd reset all`, `/ayd list` | `sphinx.density.edit` | Ore multipliers. Changes apply after a restart |

A shop owner opens the real chest to stock it and collect payment. Other players get a read-only screen. Clicking an item buys it when the buyer has the payment and room, and the shop chest has room for the payment. If any check fails, no items move.

## Permissions

Without a permissions mod, operator levels apply as before. With LuckPerms or another Fabric permissions mod, a node that is set decides.

| Node | Default without a grant | Replaces |
| --- | --- | --- |
| `sphinx.admin` | Level 4. `/sentinel reload` uses `permissions.reload_level` from `sentinel.toml` | `sentinel.command.reload` for `/sentinel reload` |
| `sphinx.locksmith.admin` | Level 2 | Locksmith's level 2 check |
| `sphinx.locksmith.sell` | Everyone | No earlier check |
| `sphinx.sentinel.ban` | `permissions.sban_level` from `sentinel.toml` (3) | `sentinel.command.sban` |
| `sphinx.density.edit` | Level 2 | Are You Dense's level 2 check |

Existing Sentinel grants keep working. For `/sban`, Sphinx Kit checks in this order:

1. `sphinx.sentinel.ban`, if a permissions mod sets it to true or false.
2. Otherwise `sentinel.command.sban`, if it is set to true or false. Old grants and denials still apply.
3. Otherwise the operator level from `sban_level`.

`/sentinel reload` checks `sphinx.admin`, then `sentinel.command.reload`, then `reload_level`, in the same way. To move to the new nodes, grant the `sphinx.*` node and then unset the old `sentinel.*` node.

## Upgrade from the standalone mods

Sphinx Kit reads the existing data in place and imports settings once.

| From | What happens on first start |
| --- | --- |
| Locksmith | Shops, prepared chests and regions load from the same world data and tag. Nothing is copied |
| Sentinel | `config/sentinel.toml` is copied to `config/sphinx/sentinel.toml` with a `[features]` section added. `config/sentinel/sentinel.db` stays where it is |
| Are You Dense | `config/are-you-dense.toml` is copied to `config/sphinx/density.toml` |

The import only runs when the destination file is missing, so later edits survive restarts. The original files are left untouched.

1. Stop the server and make a backup.
2. Update the server to Minecraft 26.4 and Fabric API for 26.4.
3. Replace the standalone jars with Sphinx Kit.
4. Start the server. Check `/sphinx status` and the log for import messages.
5. Review `config/sphinx/` and remove the old config files once you are satisfied.

If Sphinx Kit cannot read `locksmith/shops.dat` or `locksmith/regions.dat`, or finds them in a layout Locksmith never writes, it shuts the server down as soon as it has started. The unreadable file is left as it was, so shop protection is never lost to an empty copy. Restore the file from a backup, or move it away to start without it. Single shop records that cannot be read, for example one priced in an item from a removed mod, are kept on disk unchanged and logged. Their chests stay closed to everyone but the owner and shop admins until the record can be read again.

## Backups

Back up these before installing, upgrading or rolling back:

- the world folder, which holds `data/locksmith/`
- `config/sphinx/`, and the standalone files `config/sentinel.toml` and `config/are-you-dense.toml`
- `config/sentinel/sentinel.db` with its `-wal` and `-shm` files, copied while the server is stopped
- `banned-players.json` and `whitelist.json`

## Roll back

1. Stop the server.
2. Remove `sphinx-kit-*.jar` from `mods/`.
3. Restore the backup taken before the upgrade, including the world.
4. Put the standalone mods and the matching Minecraft and Fabric versions back.

Sphinx Kit writes shops, regions and the Sentinel database in the formats the standalone mods read, so data created after the upgrade stays readable by them. Settings changed in `config/sphinx/` are not copied back to the standalone files. The standalone mods target Minecraft 26.3, and Minecraft does not support loading a 26.4 world in 26.3, so restore the pre-upgrade world backup when going back to 26.3.

## Build

Requires JDK 25.

```sh
./gradlew clean build
```

The installable jar is `build/libs/sphinx-kit-<version>.jar`.

## Test

```sh
./gradlew test
JAVA_HOME=/path/to/jdk-25 python3 scripts/smoke_server.py --accept-eula
```

`./gradlew test` runs the unit tests. `scripts/smoke_server.py` builds the release jar and a test-only mod (`sphinx-testkit`, never shipped), then starts disposable dedicated servers in `build/smoke/`. Each server runs offline on 127.0.0.1 with a fixed seed, generated fixtures and fake Discord credentials. The servers' network traffic is sent to a closed local port, so no Discord guild or Mojang service is contacted, and `SENTINEL_*` variables are removed from their environment so a real bot token is never used. The script itself downloads Fabric API, the Fabric server launcher and LuckPerms-Fabric into `build/smoke/cache/`. The LuckPerms servers may also reach `libraries.luckperms.net` and `repo1.maven.org`, where LuckPerms fetches its own libraries on first start. The test servers need Minecraft's EULA, so the script refuses to run until you pass `--accept-eula`. Run single phases by name: `core`, `density`, `locksmith`, `sentinel`, `upgrade`, `luckperms`, `release`. Logs go to `build/smoke/logs/` and results to `build/smoke/results.json`.

## Verification

Results for 1.0.0, from `./gradlew clean build` and a full `scripts/smoke_server.py` run on macOS with Java 25.

- 39 unit tests pass.
- 164 smoke checks pass across seven phases: core 13, density 24, locksmith 47, sentinel 18, upgrade 26, luckperms 8, release 28.
- Diamond ore in the same 64 fresh chunks: vanilla 1652, Density on with defaults 1652, multiplier 0 gives 0, 0.5 gives 765, 2.5 gives 4075, and 1652 again after Density is switched off.
- A vanilla 26.4 protocol client joins with every module on, with every module off, and with LuckPerms installed.
- Each standalone mod, and the real Sentinel 1.0 jar, stops startup with Fabric's incompatibility message when installed next to Sphinx Kit.

Not verified: a live Discord guild (slash commands, role updates and whitelisting through Discord ran only against unit-tested code paths and a simulated outage), LuckPerms checks for players who are online (the test players are fake, so LuckPerms was asked through Fabric's offline-player permission context), upgrade fixtures produced by the original mods themselves (they were written by hand in the originals' format), and a rollback to the standalone mods.

## License

MIT, see [LICENSE](LICENSE). Sentinel and Are You Dense were released under MIT and Locksmith under CC0-1.0. Their notices ship in the jar under `META-INF/licenses/`.
