# Sphinx Kit

Sphinx Kit is one server-side Fabric mod for Minecraft 26.4. It combines three mods and adds Item Manager:

| Module | Formerly | What it does |
| --- | --- | --- |
| `locksmith` | Locksmith (SafeSale) | Player shops in vanilla chests, with owner access, a buyer screen and shop regions |
| `sentinel` | Sentinel | Discord whitelisting, account links, timed bans with a Discord role |
| `density` | Are You Dense | Ore density multipliers for newly generated terrain |
| `item-manager` | New | Per-item loot rates, survival possession limits and enchanting rules |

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
4. Start the server. It writes every setting to `config/sphinx/sphinx.toml` and no other settings file.

The jar bundles JDA and Jackson TOML, relocated under `net.caramel.sphinx.shadow`, and the SQLite driver under its own `org.sqlite` package, which it needs to find its native library. Use `sphinx-kit-<version>.jar`. The `-slim` jar lacks these libraries and cannot run alone.

## Configure

Every setting lives in one file, `config/sphinx/sphinx.toml`, with one table per module. A fresh install writes the file with every module on and every setting at its default. Sphinx Kit never adds comments. Your own comments, blank lines and key order stay as you wrote them, also when `/ayd`, `/im` or Sentinel's Discord commands save a change.

```toml
[locksmith]
enabled = true
default_spawn_radius = 100

[sentinel]
enabled = true

[sentinel.discord]
enabled = true
token = ""
guild_id = ""

[sentinel.whitelist]
enabled = true
channel_id = ""
# ...

[sentinel.bans]
enabled = true
max_days = 365
# ...

[sentinel.permissions]
sban_level = 3
reload_level = 4
discord_admin_role_ids = []

[density]
enabled = true

[density.ores]

[item-manager]
enabled = true
count_bundle_contents = true
count_shulker_contents = true
```

`enabled` in a module's table switches the module. A missing `enabled` counts as `true`. Switches apply at the next restart. A module that cannot start, for example because its settings are invalid, is reported as failed in `/sphinx status` and the log, and runs as if switched off. A switched-off Locksmith still keeps shop chests closed to other players.

### Settings reference

A missing setting takes its default. An unknown setting, a value of the wrong type or a value out of range is an error.

| Setting | Default | Allowed | Applies |
| --- | --- | --- | --- |
| `locksmith.default_spawn_radius` | `100` | Whole number of at least 0. The spawn radius for worlds with no saved one | `/sphinx reload` |
| `sentinel.discord.enabled` | `true` | `true` or `false`. Off disconnects the bot | `/sentinel reload` or `/sphinx reload` |
| `sentinel.discord.token` | `""` | Bot token. The `SENTINEL_TOKEN` environment variable overrides it and is never written to the file. Empty turns Discord off | Same |
| `sentinel.discord.guild_id` | `""` | Empty or a Discord ID of 17 to 20 digits. Empty turns Discord off | Same |
| `sentinel.whitelist.enabled` | `true` | `true` or `false` | Same |
| `sentinel.whitelist.channel_id`, `add_role_id`, `remove_role_id` | `""` | Empty or a Discord ID of 17 to 20 digits | Same |
| `sentinel.whitelist.success_emoji` | `"✅"` | Text | Same |
| `sentinel.whitelist.not_found_message`, `already_linked_message`, `account_taken_message`, `error_message` | Sentinel's replies | Text. `{linked}` and `{username}` are replaced | Same |
| `sentinel.bans.enabled` | `true` | `true` or `false`. Off removes `/sban` | Same |
| `sentinel.bans.log_channel_id`, `banned_role_id` | `""` | Empty or a Discord ID of 17 to 20 digits | Same |
| `sentinel.bans.max_days` | `365` | Whole number of at least 1 | Same |
| `sentinel.bans.expiry_check_interval` | `60` | Seconds, from 5 to 86400 | Same |
| `sentinel.bans.date_format` | `"dd-MM-yyyy HH:mm z"` | A Java date pattern | Same |
| `sentinel.bans.timezone` | `""` | Empty for the server's zone, or a zone such as `UTC` or `Europe/Amsterdam` | Same |
| `sentinel.bans.log_message`, `kick_message` | Sentinel's messages | Text. `{user}`, `{ends}` and `{reason}` are replaced | Same |
| `sentinel.permissions.sban_level` | `3` | Operator level from 0 to 4 | Same |
| `sentinel.permissions.reload_level` | `4` | Operator level from 0 to 4 | Same |
| `sentinel.permissions.discord_admin_role_ids` | `[]` | List of Discord role IDs in quotes | Same |
| `density.ores."<block id>"` | No entries, vanilla | Number from 0 to 10, keyed by a block ID such as `"minecraft:diamond_ore"` | Restart. Affects newly generated chunks only |
| `item-manager.count_bundle_contents`, `count_shulker_contents` | `true` | `true` or `false` | `/sphinx reload` |
| `item-manager.items."<item id>"` | No rules | `rate`, `limit` and `enchant`, see [Item Manager](#item-manager) | Immediately after `/im`, or `/sphinx reload` |

### Reloading and status

`/sphinx reload` reads the file once and applies each module's table on its own. A module whose table is invalid keeps its last valid settings while the others apply. When the file cannot be read or is not valid TOML, nothing is applied. Switch changes wait for a restart. `/sentinel reload` applies the Sentinel table the same way and reconnects to Discord.

`/sphinx status` checks the file as it is on disk right now, so you can find a mistake before you reload. It never applies settings, writes files or reconnects Discord. Each problem names the file, the line and column when they are known, the module and the setting, then what happens. Status and reload never show a value from the file, so a token in a broken line stays out of chat and logs.

```text
config/sphinx/sphinx.toml · line 2, column 24
Locksmith · locksmith.default_spawn_radius must be a whole number of at least 0.
A reload would keep the current Locksmith settings.
```

```text
config/sphinx/sphinx.toml · line 12, column 9
Invalid TOML. No settings were applied.
```

After a failed reload, status says `Last reload failed for <module>. Previous settings remain active.` until a reload applies. A valid edit that is not yet reloaded is reported as not active yet. A switch that differs from the running state shows as, for example, `locksmith: enabled (disabled after restart)`.

When the file is not valid TOML, names a module that does not exist or has a switch that is not `true` or `false` at startup, the server stops with the location in the log and the file is left as it was. There is no command available then. A module with invalid settings at startup fails alone. Sentinel instead starts with its defaults, so `/sban` and its database stay available, and status reports the problem.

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
| `/sphinx status` | `sphinx.admin` | Settings problems with their location, Discord connection, shop and ore counts, pending restarts. Never shows secrets or setting values |
| `/sphinx reload` | `sphinx.admin` | Re-read `sphinx.toml` and apply every valid module table |
| `/locksmith sell <amount> <item>`, `/ls ...` | `sphinx.locksmith.sell` | Turn the chest in your hand into a prepared shop chest |
| Rename a chest to `<amount> <item>` in an anvil | `sphinx.locksmith.sell` | Same, for example `10 diamond` |
| `/locksmith admin` | `sphinx.locksmith.admin` | Toggle opening any shop chest |
| `/locksmith region pos1`, `pos2`, `confirm <name>`, `list`, `delete <name>`, `preview [name]`, `enforce <true/false>`, `spawnradius <radius>` | `sphinx.locksmith.admin` | Shop regions |
| `/sban <player> <days> <reason>` | `sphinx.sentinel.ban` | Timed ban, posted to Discord with the banned role |
| `/sentinel reload` | `sphinx.admin` | Re-read the Sentinel settings and reconnect to Discord |
| `/sentinel channel`, `role`, `settings` (Discord) | Manage Server or `discord_admin_role_ids` | Pick Sentinel's channels and roles from Discord |
| `/ayd set <block> <multiplier>`, `/ayd reset <block>`, `/ayd reset all`, `/ayd list` | `sphinx.density.edit` | Ore multipliers. Changes apply after a restart |
| `/im rates <item> <rate>` | `sphinx.itemmanager.edit` | Multiply newly generated loot of an item. `0` suppresses it, `1` is vanilla |
| `/im limit <item> <count>`, `/im limit <item> reset` | `sphinx.itemmanager.edit` | Cap how many of an item a survival player can hold, or remove the cap |
| `/im enchant <item> <true/false>` | `sphinx.itemmanager.edit` | Allow or block new and upgraded enchantments on an item |

A shop owner opens the real chest to stock it and collect payment. Other players get a read-only screen. Clicking an item buys it when the buyer has the payment and room, and the shop chest has room for the payment. If any check fails, no items move.

## Item Manager

Item Manager keeps one server-wide rule per item ID. `diamond` and `minecraft:diamond` name the same item, and items from other mods work by their full ID. A rule ignores names, damage and enchantments, and every stack keeps its components when it moves.

```toml
[item-manager]
enabled = true
count_bundle_contents = true
count_shulker_contents = true

[item-manager.items."minecraft:diamond"]
rate = 2.0
limit = 16

[item-manager.items."minecraft:diamond_sword"]
enchant = false
```

The file stores only rules that differ from the defaults: rate `1`, no limit, enchanting allowed. A rule set back to all defaults is removed. `/im` changes only the keys of that rule, saves `sphinx.toml` atomically and applies the change at once. When a save fails, the old settings stay in effect and the command says why. When the Item Manager table was edited on disk since it was last applied, or the last reload of it failed, `/im` refuses the edit and leaves the file alone. Run `/sphinx reload` first. `/ayd` and Sentinel's Discord commands follow the same rule for their tables. Invalid Item Manager settings at startup leave the file untouched, and only Item Manager fails to start. Rules for items that are not registered, for example from a removed mod, stay in the file and apply to nothing. `/sphinx status` lists them.

`/im` and the file accept the same values. Rates are finite numbers from 0 to 100. Limits are whole numbers from 0 to 2147483647. Enchanting is `true` or `false`. Anything else is refused with the offending value.

### Loot rates

A rate scales newly generated loot once, after Fortune, Looting, Silk Touch and the loot table's own functions. It applies to block drops, mob death loot, fishing rewards, loot from shearing, brushing, harvesting berries or honeycomb and villager gifts, and the loot that fills a chest, barrel, chest minecart or other container the first time it is opened. For `n` items at rate `r`, Item Manager produces `floor(n × r)`, plus one more with probability equal to the fractional part. At `0.5`, four diamonds become two, and one diamond drops half of the time. At `1.5`, four become six. One generated stack never grows past 6,400 items.

Rates never touch possessions or administrative grants: player deaths, mob equipment, spilled container contents, filled shulker boxes, bundles and other drops carrying stored items, crafting, trades, Locksmith purchases, `/give`, `/loot` and overflow drops keep their amounts. Silk Touch diamond ore is a `diamond_ore` item, so a diamond rule leaves it alone. Drops a mob spawns directly rather than from its loot table, such as the Wither's nether star, keep their amounts. Density's ore placement is separate.

Container loot is placed in two parts. The ordinary amount, at most what the loot table rolled, is placed as in vanilla. Bonus items then go only into stacks of the same item that have room and into empty slots. Stored items are never replaced, and bonus items that do not fit are not created. A container is filled once, so reopening it never rerolls.

Ordinary block loot rules apply to player-placed blocks too. Boosting an item that a block drops as itself, such as `minecraft:dirt`, lets players place and break that block repeatedly for profit.

### Possession limits

A limit caps how many of an item a survival or adventure player holds. Counted places are the inventory and hotbar, armor and offhand, the cursor, and the input slots of crafting grids and other workstations, each counted once. Chests, ender chests, furnaces, shop displays and result previews do not count. A carried shulker box or bundle counts as itself, and its contents count when `count_shulker_contents` or `count_bundle_contents` is on. A shulker box that is not counted hides everything inside it, bundles included. Creative and spectator players and administrative commands are outside the limits.

Limits are checked before items move, from what the player holds at that moment. Nothing is ever removed to enforce a lowered limit. Players above it can still rearrange, use, deposit and drop their items.

| Source | When only part fits | When nothing fits |
| --- | --- | --- |
| Item on the ground, arrow or trident | Take what fits. The rest stays on the ground | The item stays where it is |
| Chest or other storage, including a furnace's output | Move what fits. The rest stays in its slot | The slot is left alone |
| Lectern or chiseled bookshelf | Take the book if it fits | The book stays where it is |
| Completed craft, trade, Locksmith purchase, advancement reward, or any other use of an item, block, entity or menu button: a filled bucket or bottle, a recipe remainder, the bucket left after drinking milk, a shelf swap, armor taken from a stand, an enchanted book | Deliver what fits. The rest drops at the player's feet | The whole result drops at the player's feet |
| Purchase the buyer cannot pay for | Nothing changes | Nothing changes |

A container whose counted contents would break a limit is moved whole or not at all. Shift-crafting and shift-trading stop after the first result that overflows, so no further ingredients are used. With 14 of 16 planks, crafting one log keeps two planks and drops two. With 10 of 16 and a stack of logs, shift-crafting uses two logs, keeps six planks, drops two and stops.

Overflow drops land at the player's feet without being thrown. They are ordinary items that anyone can pick up and that despawn as usual. They are never scaled by rates, and they count against the limit when picked up again. There is no claim command or reserved storage.

A Locksmith shop takes payment and gives stock exactly once. When a limit applies to the stock, the purchase goes ahead even if the buyer's inventory is full, and whatever does not fit is dropped. Without a limit, a full inventory still refuses the purchase as before.

### Enchanting

With `/im enchant <item> false`, an enchanting table offers nothing for that item and refuses an offer that was shown before the rule changed. An anvil shows no result that adds an enchantment to that item or raises a level, whether from a book or another item. Repairs and renames that keep its enchantments still work, and existing enchanted gear and loot are untouched. The rule follows the target item, so a sword rule leaves books enchantable. Blocked actions cost no levels, lapis, books, materials or anvil durability.

## Permissions

Without a permissions mod, operator levels apply as before. With LuckPerms or another Fabric permissions mod, a node that is set decides.

| Node | Default without a grant | Replaces |
| --- | --- | --- |
| `sphinx.admin` | Level 4. `/sentinel reload` uses `sentinel.permissions.reload_level` | `sentinel.command.reload` for `/sentinel reload` |
| `sphinx.locksmith.admin` | Level 2 | Locksmith's level 2 check |
| `sphinx.locksmith.sell` | Everyone | No earlier check |
| `sphinx.sentinel.ban` | `sentinel.permissions.sban_level` (3) | `sentinel.command.sban` |
| `sphinx.density.edit` | Level 2 | Are You Dense's level 2 check |
| `sphinx.itemmanager.edit` | Level 2 | No earlier check |

Existing Sentinel grants keep working. For `/sban`, Sphinx Kit checks in this order:

1. `sphinx.sentinel.ban`, if a permissions mod sets it to true or false.
2. Otherwise `sentinel.command.sban`, if it is set to true or false. Old grants and denials still apply.
3. Otherwise the operator level from `sban_level`.

`/sentinel reload` checks `sphinx.admin`, then `sentinel.command.reload`, then `reload_level`, in the same way. To move to the new nodes, grant the `sphinx.*` node and then unset the old `sentinel.*` node.

## Upgrade

Sphinx Kit reads existing world data in place. It builds `config/sphinx/sphinx.toml` once, when the file is missing or holds only the old `[modules]` switches. Each module's table comes from the first of these files that exists, or from the defaults when none does.

| Module | Imported from, first match wins |
| --- | --- |
| `locksmith` | `config/sphinx/locksmith.toml` |
| `sentinel` | `config/sphinx/sentinel.toml`, then the standalone `config/sentinel.toml` |
| `density` | `config/sphinx/density.toml`, then the standalone `config/are-you-dense.toml` |
| `item-manager` | `config/sphinx/item-manager.toml` |

The switches come from the old `[modules]` table. A missing switch counts as `true`. The `[features]` switches of an earlier Sphinx Kit `sentinel.toml` become `enabled` in `sentinel.discord`, `sentinel.whitelist` and `sentinel.bans`.

The upgrade checks every source before it writes anything. If one is not valid TOML or has an invalid setting, the server stops with the file, the location and the setting in the log, and nothing changes. Fix that file, or move it away to use that module's defaults, then start again. Otherwise Sphinx Kit copies the old `sphinx.toml` byte for byte to `sphinx.toml.switches.bak`, and never overwrites an existing backup, so a second upgrade writes `sphinx.toml.switches-1.bak`. Then it replaces `sphinx.toml` atomically. The old module files are left untouched and are not read again. An interrupted upgrade runs again at the next start.

The import never copies the Sentinel database. `config/sentinel/sentinel.db` stays where it is, with its links and bans.

1. Stop the server and make a backup.
2. Update the server to Minecraft 26.4 and Fabric API for 26.4.
3. Replace the standalone jars, or the earlier Sphinx Kit jar, with this one.
4. Start the server. The log lists the file each module's settings came from.
5. Run `/sphinx status`. Review `config/sphinx/sphinx.toml`, then remove the old module files once you are satisfied.

Upgrading keeps every world, shop, link, ban and setting. Item Manager starts with no rules, so gameplay is unchanged until you add one. Existing inventories and stored items are left as they are when limits change.

If Sphinx Kit cannot read `locksmith/shops.dat` or `locksmith/regions.dat`, or finds them in a layout Locksmith never writes, it shuts the server down as soon as it has started. The unreadable file is left as it was, so shop protection is never lost to an empty copy. Restore the file from a backup, or move it away to start without it. Single shop records that cannot be read, for example one priced in an item from a removed mod, are kept on disk unchanged and logged. Their chests stay closed to everyone but the owner and shop admins until the record can be read again.

## Backups

Back up these before installing, upgrading or rolling back:

- the world folder, which holds `data/locksmith/`
- `config/sphinx/`, including `sphinx.toml` and any `sphinx.toml.switches*.bak`, and the standalone files `config/sentinel.toml` and `config/are-you-dense.toml`
- `config/sentinel/sentinel.db` with its `-wal` and `-shm` files, copied while the server is stopped
- `banned-players.json` and `whitelist.json`

## Roll back

To go back to an earlier Sphinx Kit build with one file per module:

1. Stop the server and back up `config/sphinx/`.
2. Move `sphinx.toml` away, and rename `sphinx.toml.switches.bak` to `sphinx.toml`. Earlier builds cannot read the combined file.
3. Install the earlier jar and start the server.

The earlier build reads the module files the upgrade left in place, so settings changed after the upgrade are lost. Copy them from the combined file by hand first. Builds without Item Manager reject the `item-manager` switch, so remove it from the restored `sphinx.toml`. Items players gained stay where they are.

To go back to the standalone mods:

1. Stop the server.
2. Remove `sphinx-kit-*.jar` from `mods/`.
3. Restore the backup taken before the upgrade, including the world.
4. Put the standalone mods and the matching Minecraft and Fabric versions back.

Sphinx Kit writes shops, regions and the Sentinel database in the formats the standalone mods read, so data created after the upgrade stays readable by them. Settings changed in `config/sphinx/sphinx.toml` are not copied back to the standalone files. The standalone mods target Minecraft 26.3, and Minecraft does not support loading a 26.4 world in 26.3, so restore the pre-upgrade world backup when going back to 26.3.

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

`./gradlew test` runs the unit tests. `scripts/smoke_server.py` builds the release jar and a test-only mod (`sphinx-testkit`, never shipped), then starts disposable dedicated servers in `build/smoke/`. Each server runs offline on 127.0.0.1 with a fixed seed, generated fixtures and fake Discord credentials. The servers' network traffic is sent to a closed local port, so no Discord guild or Mojang service is contacted, and `SENTINEL_*` variables are removed from their environment so a real bot token is never used. The script itself downloads Fabric API, the Fabric server launcher and LuckPerms-Fabric into `build/smoke/cache/`. The LuckPerms servers may also reach `libraries.luckperms.net` and `repo1.maven.org`, where LuckPerms fetches its own libraries on first start. The test servers need Minecraft's EULA, so the script refuses to run until you pass `--accept-eula`. Run single phases by name: `core`, `density`, `locksmith`, `sentinel`, `upgrade`, `luckperms`, `item-manager`, `status`, `release`. Start a server with `-Dsphinx.trace-settings-io=true` to log every settings read and write with its thread. Logs go to `build/smoke/logs/` and results to `build/smoke/results.json`.

## Verification

Results for 1.0.0, from `./gradlew clean build` and a full `scripts/smoke_server.py` run on macOS with Java 25.

- 105 unit tests pass.
- 376 smoke checks pass across nine phases: core 25, density 25, locksmith 47, sentinel 25, upgrade 40, luckperms 9, item-manager 156, status 13, release 36.
- Settings I/O, traced on a running server with 31 item rules: `/sphinx reload` and `/sphinx status` each read `sphinx.toml` once on a settings thread and write nothing. Each `/ayd`, `/im` or Discord ID edit replaces the file once.
- Upgrades from the split files and from the standalone mods produce the same typed settings the old readers produced, leave every source file byte for byte unchanged, and back up the old switches file.
- Item Manager runs on a real server at rates 0, 0.5, 1 and 2, with caps across ground pickups, chest clicks, crafting, trading, Locksmith purchases, nested shulker boxes and bundles, shelves, lecterns, chiseled bookshelves, drinking, recipe remainders and the enchanting table and anvil.
- Item Manager cost, measured per operation in the worst case (a capped player carrying 35 filled shulker boxes): a blocked pickup 10.6 µs with rules against 1.0 µs without, a chest shift-click 29 µs against 2.1 µs. Uncapped items skip the count. A 200-tick load of 200 blocked pickups, 100 shift-clicks and 200 loot rolls per tick took 8.9 ms of work at p95 with rules, 0.9 ms without and 1.2 ms with the module off. Single-operation numbers vary by up to 50% between runs.
- Diamond ore in the same 64 fresh chunks: vanilla 1652, Density on with defaults 1652, multiplier 0 gives 0, 0.5 gives 765, 2.5 gives 4075, and 1652 again after Density is switched off.
- A vanilla 26.4 protocol client joins with every module on, with every module off, and with LuckPerms installed.
- Each standalone mod, and the real Sentinel 1.0 jar, stops startup with Fabric's incompatibility message when installed next to Sphinx Kit.

Not verified: a vanilla client's view of Item Manager (inventory resync after a refused click, enchanting previews, reconnecting while over a limit), a live Discord guild (slash commands, role updates and whitelisting through Discord ran only against unit-tested code paths and a simulated outage), LuckPerms checks for players who are online (the test players are fake, so LuckPerms was asked through Fabric's offline-player permission context), upgrade fixtures produced by the original mods themselves (they were written by hand in the originals' format), a rollback to the standalone mods, and a rollback to an earlier Sphinx Kit build from `sphinx.toml.switches.bak`.

## License

MIT, see [LICENSE](LICENSE). Sentinel and Are You Dense were released under MIT and Locksmith under CC0-1.0. Their notices ship in the jar under `META-INF/licenses/`.
