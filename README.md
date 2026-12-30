# Sphinx Kit

(written by claude with hate from caramel)

A server-side Fabric mod for Minecraft 26.4.

- **Locksmith** adds chest shops and shop regions.
- **Sentinel** links Discord accounts, manages whitelisting and handles timed bans.
- **are-you-dense (ayd)** changes ore generation in new chunks.
- **Item Manager** sets loot rates and chances, inventory limits and enchanting rules, and which death drops only their owner can pick up.
- **Soulbook** binds a signed book to its signer. Burning, drowning or dropping the book acts on that player.
- **Towns** lets admins appoint town leaders, who manage their members. Anyone can view town history.
- **Lockout** controls which dimensions players can enter through portals.
- **Totem** makes players wait between uses of a Totem of Undying, 30 seconds by default.

Each module can be disabled.

## Install

Requires Java 25+, Fabric Loader 0.20.1 or above, and Fabric API.

You can download a compiled version of the mod [here](https://github.com/IDontCaramel/Sphinx-Kit/releases).

## Development

Build your local checkout with JDK 25+:

```sh
./gradlew build
```

The installable jar is `build/libs/sphinx-kit-<version>.jar`. Run `./gradlew test` for unit tests.

## Local test server

Requires Java 25+, Python 3.11+ and internet access for the initial downloads. To accept the [Minecraft EULA](https://aka.ms/MinecraftEULA), build the current checkout and start the server:

```sh
python3 scripts/local_server.py --accept-eula
```

Join **localhost:25565** using Minecraft **26.4**. A vanilla client works. The server runs in creative mode, requires a signed-in Minecraft account and only accepts connections from this computer. Discord integration is disabled for this server.

In the server console, use `op YourMinecraftName` to grant yourself access to admin commands. Type `stop` to save and shut down.

For subsequent runs, use `python3 scripts/local_server.py`. It rebuilds the mod while preserving the world and settings in `run/local-server/`. Use `--skip-build` to start the existing build. Server settings are in `run/local-server/server.properties`; module settings are in `run/local-server/config/sphinx-kit/sphinx-kit.toml`. Local server files are ignored by Git.

## Configuration

Start the server once to create `config/sphinx-kit/sphinx-kit.toml`. Edit the generated settings, then run `/sphinx-kit reload`. Run `/sphinx-kit status` to check for errors.

Each module has an `enabled` setting under its own table: `[locksmith]`, `[sentinel]`, `[density]`, `[item-manager]`, `[towns]`, `[soulbook]`, `[lockout]` and `[totem]`. Set it to `false` and restart to disable that module. Are You Dense uses the table name `density`.

For Discord, set `token` and `guild_id` under `[sentinel.discord]`, or supply the token through the `SENTINEL_TOKEN` environment variable. Use `/sentinel reload` after changing the settings. In Discord, `/sentinel channel`, `/sentinel role` and `/sentinel settings` configure channels and roles.

To link players who were whitelisted before the bot was installed, run `/sentinel link-existing` in Discord and pick the channel where they posted their Minecraft names. It searches the whole channel for each whitelisted name, ignoring case, and links the player to the Discord user who posted it. Set `preview` to `True` to see the result without saving it. Names it can't match to one user are listed and left unlinked. It does not change roles.

Under `[towns]`, `min_players` (default 3) and `max_players` (default 10) both count the owner. A new town is disbanded if it does not reach `min_players` within 1 hour. The hour keeps running while the server is off. A settings file from an earlier version has no `[towns]` table. The defaults apply until you add one.

## Commands

| Command | Use |
| --- | --- |
| `/sphinx-kit status` | Check module states and configuration problems |
| `/sphinx-kit reload` | Apply configuration changes |
| `/locksmith sell 10 diamond` | Prepare the chest in your hand as a shop priced at 10 diamonds |
| `/locksmith admin` | Toggle admin access to shop chests |
| `/locksmith region` | Manage shop regions |
| `/sban <player> <days> <reason>` | Apply a timed ban |
| `/ayd set minecraft:diamond_ore 2` | Double diamond ore generation after a restart, in new chunks only |
| `/ayd reset all` | Restore vanilla ore generation after a restart |
| `/im rates minecraft:diamond 2` | Double newly generated diamond loot |
| `/im chance minecraft:heavy_core` | Show the current rule and original odds by loot table |
| `/im chance minecraft:heavy_core 25` | Set a 25% chance of a heavy core per eligible reward |
| `/im chance minecraft:heavy_core reset` | Restore the original odds for each source |
| `/im limit minecraft:diamond 16` | Limit survival players to carrying 16 diamonds |
| `/im limit minecraft:diamond reset` | Remove that possession limit |
| `/im enchant minecraft:diamond_sword false` | Block new enchantments on diamond swords |
| `/im enchant minecraft:diamond_sword minecraft:sharpness 3` | Let players add Sharpness to diamond swords only up to level 3. Use 0 to block it |
| `/im enchant minecraft:diamond_sword minecraft:sharpness reset` | Remove that enchantment limit |
| `/im enchant minecraft:diamond_sword reset` | Remove every enchanting rule from diamond swords |
| `/im reset minecraft:diamond` | Remove every rule for diamonds: rate, chance, limit and enchanting |
| `/im reset all` | Remove the rules for all items. Death drop protection stays as set |
| `/im protect armor` | Reserve dropped armor for the player who died for 4 minutes |
| `/im protect armor false` | Let anyone pick up dropped armor again |
| `/pickup allow <player>` | Let an online player pick up your protected items from one death, or take that permission away. Anyone can use this |
| `/town create <name> <player>` | Create a town with the given player as leader. Requires `sphinx-kit.towns.admin` (operator level 2 by default) |
| `/town stats` | List disbanded towns and their leaders, newest first |
| `/town stats <name>` | Show the leader, current or final roster, and previous members for each town that used this name |
| `/town invite <player>` | Invite an online player to your town. They join by clicking the green accept text within 5 minutes |
| `/town leave` | Leave the town you are in |
| `/town remove <player>` | Remove a player from your town |
| `/town disband` | Disband your town, after `/town confirm` |
| `/town disband <name>` | Disband any town as an operator, after `/town confirm` |
| `/soulbook reset <player>` | Disable the player's soulbook so they can make a new one |
| `/lockout` | Show locked dimensions and the number of players with a bypass |
| `/lockout lock <dimension>` | Block portal travel into `nether`, `end` or `overworld` |
| `/lockout unlock <dimension>` | Allow portal travel into that dimension again |
| `/lockout whitelist add <player>` | Let that player bypass all dimension locks |
| `/lockout whitelist remove <player>` | Remove that player's bypass |
| `/lockout logs` | Show the last 10 blocked attempts, newest first |
| `/totem cooldown` | Show the totem cooldown |
| `/totem cooldown 30` | Make players wait 30 seconds between totem uses. Use 0 for no cooldown |

Place a prepared shop chest and open it to stock items and collect payment. Other players open a buying screen.

Loot rates and chances cover block drops, mobs, fishing, chests and other containers, vaults, trial spawner rewards, suspicious sand and gravel, piglin bartering, and shearing, harvesting and villager gifts. They leave `/loot`, advancement rewards and equipment that mobs wear unchanged.

- **Rate** multiplies how many of an item drop when loot includes it. It does not make the item appear more often.
- **Chance** sets the percentage of eligible rolls that should include the item, before quantity scaling. An ominous vault normally has a 7.5% chance of a heavy core. Set `25` for one in four, `1` for 1%, or `0` to remove it. Use `reset` to restore each source's original odds.

Both commands accept numbers from 0 to 100, including decimals. A rate of 1 gives the original quantity. Chance rules apply across all eligible sources. The lookup shows zero-luck odds for supported weighted tables and marks contextual odds as variable. For complex conditions, the game has up to 99 extra rolls to find an eligible result, so rare conditional drops can fall short of the target. Structure maps cannot be boosted. Container space and single-item sources can also limit rewards.

New overrides use `chance_percent` in the settings file. Existing `chance` multipliers keep their old behavior until you set a percentage or reset that item.

Item Manager changes save immediately. Limits leave existing items intact, and enchanting rules leave existing enchantments intact.

Enchanting rules apply at enchanting tables and anvils. A table never rolls a blocked enchantment and lowers a limited one to its limit. An anvil shows no result when it would add or raise an enchantment past the limit. Enchanted gear from loot, trades and commands is not affected.

`/im protect` takes one of these categories. When a player dies, protected items drop, but for 4 minutes only that player can pick them up. Other players, mobs and hoppers cannot take them. After that, anyone can take them for 1 minute until they despawn. Time does not pass for items in unloaded chunks. Fire, lava, explosions and the void still destroy them. Protected items inside bundles or shulker boxes are not reserved. Items with Curse of Vanishing are still destroyed.

`/pickup allow <player>` lets someone else collect your protected items once, before or after you die. The first item they pick up ties the permission to that death. They can take the rest of those items, but nothing from another death. Run the command again to take the permission away, even while they are collecting. Once 4 minutes have passed since they last used it, running the command gives them a new permission instead. A server restart clears permissions.

- `armor`: armor worn by players, elytra and shields
- `tools`: pickaxes, axes, shovels, hoes, shears, brushes, fishing rods, and flint and steel
- `weapons`: swords, axes, spears, maces, tridents, bows and crossbows
- `food`: food and drinks
- `potions`: drinkable, splash and lingering potions

## Soulbooks

Sign a book and quill with the title `soulbook` or `soul book`, or use an anvil to give a signed book either name. Capital letters and the book's contents do not matter. The book is now bound to the player who signed it, and anyone can carry it.

Each player can have only one working soulbook bound to them. Signing another, or giving another of their books either name, is refused until the current one is used up or destroyed. Soulbooks cannot be copied. If a book is lost, such as in a forgotten chest or deleted with `/clear`, an operator can run `/soulbook reset <player>`. The old book then stops working for good. Soulbooks made before this limit existed count from the first time they are dropped. Extra ones behave like ordinary books.

- **Fire or lava** burns the signer until they die. Fire Resistance protects them while it is active.
- **Water** starts drowning the signer immediately. The book stays afloat and cannot be picked up. It disappears when the signer dies. Water Breathing protects them while it is active.
- **The ground** makes the book move slowly towards the signer. It climbs obstacles less than 1.5 blocks high and looks for a way around taller ones.

A curse continues after a logout or a server restart. The signer cannot heal while it lasts. It waits while they are in creative or spectator mode, and any death ends it. Protection from a potion does not end the curse. The burning or drowning resumes when the effect runs out.

While the signer is offline or dead, or already cursed, fire throws the book back out and water leaves it floating. A book on the ground stays in place and blinks until it despawns while the signer is offline, dead or in another dimension.

## Totem cooldown

After a totem saves a player, their other totems do nothing until the cooldown ends. A player who dies while waiting does not use up the totem they hold. The wait shows on the totem in the inventory and hotbar, and continues after a logout or death. A server restart clears it.

`/totem cooldown <seconds>` accepts any whole number from 0 and saves immediately. It also applies to players who are already waiting. The setting is `cooldown_seconds` under `[totem]`. The default of 30 also applies to a settings file from an earlier version.

## Permissions

With LuckPerms, grant `sphinx-kit.admin`, `sphinx-kit.locksmith.admin`, `sphinx-kit.locksmith.sell`, `sphinx-kit.sentinel.ban`, `sphinx-kit.density.edit`, `sphinx-kit.itemmanager.edit`, `sphinx-kit.towns.admin`, `sphinx-kit.lockout.admin`, `sphinx-kit.soulbook.admin` or `sphinx-kit.totem.edit` as needed.

## License

[MIT](LICENSE). Bundled code retains its original license notices.
