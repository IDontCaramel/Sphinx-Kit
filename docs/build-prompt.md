# Build Sphinx Kit for Fabric 26.4

Implement Sphinx Kit in the `sphinx-kit/` workspace root. Deliver one working server-side Fabric mod that combines Locksmith, Sentinel, and Are You Dense. Follow [AGENTS.md](../AGENTS.md) and [ARCHITECTURE.md](../ARCHITECTURE.md). Continue through implementation and verification. A design or empty module skeleton is incomplete.

## Start with the original code

Resolve these paths from the workspace root. Read each project's instructions, sources, build files, and tests before porting it.

| Module | Complete source project | Starting points |
| --- | --- | --- |
| Density | `../are-you-dense/` | `src/main/java/net/caramel/ayd/`, `scripts/smoke_server.py` |
| Locksmith | `../SafeSale/` | `AGENTS.md`, `src/main/java/net/caramel/locksmith/` |
| Sentinel | `Sentinel/` | `src/main/java/dev/sentinel/`, `build.gradle`, `src/main/resources/sentinel-default.toml` |

The in-workspace copies of `SafeSale/`, `Sentinel/`, and `are-you-dense/` contain their complete mod sources, resources, tests, and build files. The parent-folder originals remain available for comparison. Leave all original projects intact. Port the relevant sources, resources, tests, and license notices into the new project. Exclude old build outputs, caches, worlds, credentials, and the vendored Fabric API snapshot. The finished project must build without the original directories.

## Implement and verify in order

1. **Start the server.** Set up the Gradle wrapper, Java 25, and compatible Minecraft 26.4, Fabric Loader, Fabric API, and Loom versions. Implement the core, module switches, and administration commands. Boot the packaged jar on a disposable dedicated server with every module off. Verify the reported states and a clean shutdown.
2. **Port Density.** Check the registry mixin and placement codec against 26.4. Adapt the existing smoke test. Verify default, zero, reduced, and increased multipliers in fresh chunks. Check that `/ayd` reports pending changes, restart applies them, and disabling Density restores vanilla generation.
3. **Port Locksmith.** Keep both chest creation paths, owner access, the vanilla buyer screen, admin access, and region controls. Test a purchase with separate owner and buyer accounts. Verify failed purchases move no items. Check chest removal, restart persistence, and protection with the module disabled.
4. **Port Sentinel.** Reuse its dependency packaging for JDA, TOML, and SQLite. Preserve Discord commands, whitelist linking, timed bans, role updates, and optional LuckPerms support. Test duplicate links, ban expiry, pardons, restart, and shutdown. Simulate Discord failures without contacting a live guild. Check that local moderation still works.
5. **Verify upgrades.** Use disposable copies or fixtures with existing shop records, prepared chests, regions, accounts, bans, and ore settings. Start twice, editing the new settings between runs. Confirm nothing disappears or duplicates. Verify old permission grants and denials, then document the mapping to the new nodes.
6. **Test the release jar.** Run `./gradlew clean build`. Test each module alone and all together on a dedicated 26.4 server. Check a vanilla client can join, disabled modules have no unintended effects, and invalid reloads retain working settings. Test with and without LuckPerms. Verify that installing an original mod alongside the toolkit produces a clear conflict instead of duplicate handlers.

Keep each check reproducible. The original Density smoke script writes EULA acceptance automatically. Adapt it to use an authorized test setup. Never use a production world, live Discord credentials, or real player data for test fixtures.

## Hand back the working mod

Write a README covering installation, configuration, commands, permissions, upgrade steps, backups, and rollback. Include the build and smoke-test commands. Report the installable jar path, exact dependency versions, checks run, and results. Identify any unverified behavior and the reason. Keep the work local.
