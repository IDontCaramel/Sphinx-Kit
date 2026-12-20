# Sphinx Kit

A server-side Fabric mod for Minecraft 26.4.

- **Locksmith** adds chest shops and shop regions.
- **Sentinel** links Discord accounts, manages whitelisting and handles timed bans.
- **are-you-dense (ayd)** changes ore generation in new chunks.
- **Item Manager** sets loot rates, inventory limits and enchanting rules.
- **Soulbook** binds a signed book to its signer. Burning, drowning or dropping the book acts on that player.
- **Towns** lets players create towns and manage their members.
- **Lockout** controls which dimensions players can enter through portals.

Each module can be disabled.

## Install

Requires Java 25+, Fabric Loader 0.20.1+ and Fabric API 0.169.4+26.4.

1. Stop the server and [back up its data](#updates-and-backups).
2. Run the [build script](scripts/build.sh) with Git and JDK 25+ installed:

   ```sh
   ./scripts/build.sh
   ```

   Each run fetches and builds the latest default branch from GitHub. The installable jar is `build/latest/sphinx-kit.jar`.

3. Remove any previous Sphinx Kit jar and standalone Locksmith, Sentinel or Are You Dense jars from `mods/`.
4. Copy `build/latest/sphinx-kit.jar` and Fabric API into `mods/`, then start the server.

Settings live in `config/sphinx-kit/sphinx-kit.toml`. Use `/sphinx-kit status` to check them and `/sphinx-kit reload` to apply changes. Module switches require a restart.

See the [quick guide](#quick-guide) below for setup and commands.

## Development

Build your local checkout with JDK 25+:

```sh
./gradlew build
```

The installable jar is `build/libs/sphinx-kit-<version>.jar`. Run `./gradlew test` for unit tests.

## License

[MIT](LICENSE). Bundled code retains its original license notices.

## Quick guide

### Configuration

Start the server once to create `config/sphinx-kit/sphinx-kit.toml`. Edit the generated settings, then run `/sphinx-kit reload`. Run `/sphinx-kit status` to check for errors.

Each module has an `enabled` setting under its own table: `[locksmith]`, `[sentinel]`, `[density]`, `[item-manager]`, `[towns]`, `[soulbook]` and `[lockout]`. Set it to `false` and restart to disable that module. Are You Dense uses the table name `density`.

For Discord, set `token` and `guild_id` under `[sentinel.discord]`, or supply the token through the `SENTINEL_TOKEN` environment variable. Use `/sentinel reload` after changing the settings. In Discord, `/sentinel channel`, `/sentinel role` and `/sentinel settings` configure channels and roles.

Under `[towns]`, `min_players` (default 3) and `max_players` (default 10) both count the owner. A new town is disbanded if it does not reach `min_players` within 1 hour. The hour keeps running while the server is off. A settings file from an earlier version has no `[towns]` table. The defaults apply until you add one.

### Commands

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
| `/im limit minecraft:diamond 16` | Limit survival players to carrying 16 diamonds |
| `/im limit minecraft:diamond reset` | Remove that possession limit |
| `/im enchant minecraft:diamond_sword false` | Block new enchantments on diamond swords |
| `/town create <name>` | Create a town and become its leader |
| `/town invite <player>` | Invite an online player to your town. They join by clicking the green accept text within 5 minutes |
| `/town leave` | Leave the town you are in |
| `/town remove <player>` | Remove a player from your town |
| `/town disband` | Disband your town, after `/town confirm` |
| `/town disband <name>` | Disband any town as an operator, after `/town confirm` |
| `/lockout` | Show locked dimensions and the number of players with a bypass |
| `/lockout lock <dimension>` | Block portal travel into `nether`, `end` or `overworld` |
| `/lockout unlock <dimension>` | Allow portal travel into that dimension again |
| `/lockout whitelist add <player>` | Let that player bypass all dimension locks |
| `/lockout whitelist remove <player>` | Remove that player's bypass |
| `/lockout logs` | Show the last 10 blocked attempts, newest first |

Place a prepared shop chest and open it to stock items and collect payment. Other players open a buying screen.

Item Manager changes save immediately. Limits leave existing items intact, and enchanting rules leave existing enchantments intact.

### Lockout

All dimensions start unlocked. Locks apply to the destination of Nether and End portals. For example, `/lockout lock overworld` stops players returning from the Nether through a portal. Players already in the Overworld can stay there and can leave for any unlocked destination. Commands and ordinary respawns are unaffected.

Locks and bypasses are saved with the world. The Lockout whitelist follows player UUIDs and is separate from the server login whitelist. Operators need a bypass to enter locked dimensions too.

The server appends each blocked attempt to `<world>/data/sphinx-kit/lockout_logs` with the UTC time, player name and destination. The file keeps the full history.

### Soulbooks

Sign a book and quill with the title `soulbook`, or rename a signed book to `soulbook` in an anvil. Capital letters and the book's contents do not matter. The book is now bound to the player who signed it, and anyone can carry it.

- **Fire or lava** burns the signer until they die.
- **Water** drowns the signer until they die. The book must stay in the water for 3 seconds.
- **The ground** makes the book move slowly towards the signer. It climbs obstacles less than 1.5 blocks high and looks for a way around taller ones.

A curse continues after a logout or a server restart. The signer cannot heal while it lasts. It waits while they are in creative or spectator mode, and any death ends it.

While the signer is offline or dead, or already cursed, fire throws the book back out and water leaves it floating. A book on the ground stays in place and blinks until it despawns while the signer is offline, dead or in another dimension.

### Permissions

With no permissions mod, selling and towns are available to everyone, shop administration, ore settings, item rules, Lockout commands and disbanding any town require operator level 2, timed bans default to level 3, and Sphinx administration defaults to level 4.

With LuckPerms, grant `sphinx-kit.admin`, `sphinx-kit.locksmith.admin`, `sphinx-kit.locksmith.sell`, `sphinx-kit.sentinel.ban`, `sphinx-kit.density.edit`, `sphinx-kit.itemmanager.edit`, `sphinx-kit.towns.admin` or `sphinx-kit.lockout.admin` as needed.

### Updates and backups

Stop the server before backing up the world, `config/sphinx-kit/`, `config/sentinel/`, `whitelist.json` and `banned-players.json`. Keep any old standalone configuration files when migrating.

To update, rerun `./scripts/build.sh` and replace the old Sphinx Kit jar with `build/latest/sphinx-kit.jar` while the server is stopped. Start it and run `/sphinx-kit status`. Test upgrades on a copy first. To roll back, restore the matching jar, configuration and world backup together.

Use `/sphinx-kit` or `/sk` for toolkit commands. Settings live in `config/sphinx-kit/sphinx-kit.toml`, and permission nodes start with `sphinx-kit.`. Existing `config/sphinx/sphinx.toml` settings are copied on first startup; the original file stays intact. Earlier split configs and `sphinx.*` permissions remain supported for upgrades.
