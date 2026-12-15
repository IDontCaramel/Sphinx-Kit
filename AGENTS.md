# Sphinx Kit

Read [ARCHITECTURE.md](ARCHITECTURE.md) before changing the toolkit. It records the agreed design for one server-side Fabric mod for Minecraft 26.4.

- Build Sphinx Kit at this directory's root. The existing mod directories are reference material. `Sentinel/` has its own Git history.
- Keep each feature in its own package. Put shared behavior in `core` only when multiple modules need it.
- Preserve existing worlds, player data, commands, and permissions. Test upgrades on copies.
- Update the architecture when an agreed design decision changes. Keep implementation progress out of that document.

The [initial build prompt](docs/build-prompt.md) identifies the complete source projects and acceptance checks. Use it when asked to build the toolkit.
