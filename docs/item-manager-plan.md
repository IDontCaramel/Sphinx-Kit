# Item Manager design and implementation plan

Give server operators one command, `/im`, to control new loot, survival inventory limits, and enchanting by item ID. Ship Item Manager inside the existing Sphinx Kit jar for Fabric 26.4 and Java 25. Players keep their items and can join with vanilla clients.

Read [the architecture](../ARCHITECTURE.md) and use the [kickoff prompt](item-manager-prompt.md) to start implementation. All paths below are relative to the workspace root unless a package is specified.

## Delivery order

The labels below identify proposed work units. IM-1 starts from the current project. IM-2, IM-3, and IM-4 can each start from IM-1. Land them in the order shown so the inventory tests also exercise boosted drops. Verify each unit before proceeding. Review the player and operator interactions in all four units before merging.

| Unit | Depends on | Result |
| --- | --- | --- |
| IM-1 | Current project | Module lifecycle, persistent rules, commands, and permissions |
| IM-2 | IM-1 | Generated loot scales once |
| IM-3 | IM-1 | Survival gains obey caps and preserve every item |
| IM-4 | IM-1 | Enchanting restrictions work at both stations |
| Release checks | IM-2, IM-3, IM-4 | Packaged jar works alone, alongside other modules, and with Item Manager disabled |

## Operator contract

Use one server-wide rule per registered item ID. Accept `diamond` and `minecraft:diamond` as the same item. Offer registry suggestions, including other registered namespaces. Compare item IDs regardless of name, damage, or enchantments. Preserve the actual components of every stack that moves.

| Command | Meaning | Default |
| --- | --- | --- |
| `/im rates <item> <float>` | Multiply the quantity of newly generated loot. Zero suppresses it. Values above one increase it. | `1` |
| `/im limit <item> <int>` | Cap the total per player across counted locations. Zero blocks acquisition. | Unlimited |
| `/im limit <item> reset` | Remove only this item's cap. Repeating the command is safe. | Unlimited |
| `/im enchant <item> <bool>` | Allow vanilla enchanting with `true`. Block new or upgraded enchantments with `false`. | `true` |

For example, `/im rates diamond 2` and `/im limit diamond 16` double new diamond loot and cap possession at 16. After `/im limit diamond reset`, the rate stays at two. Use `/im rates diamond 1` to restore vanilla drops. Use `/im enchant diamond_sword false` to restrict diamond swords.

Reject unknown IDs, negative numbers, nonfinite rates, fractional limits, integer overflow, and invalid booleans. Report the offending value. A successful edit confirms the canonical ID and effective setting. Preserve all unrelated settings.

### Configuration and defaults

Use the `item-manager` switch under `[modules]` in `config/sphinx/sphinx.toml`. Follow the existing default of enabled when omitted. Generate `config/sphinx/item-manager.toml` with both switches and no item overrides. This example includes overrides to demonstrate the proposed file format.

```toml
[limits]
count_bundle_contents = true
count_shulker_contents = true

[items."minecraft:diamond"]
rate = 2.0
limit = 16

[items."minecraft:diamond_sword"]
enchant = false
```

The operator requested independent storage switches and rates above one. Use the following proposed defaults and document the final choices.

- Count both storage types by default. Allow all four combinations.
- Use `sphinx.itemmanager.edit` with operator level 2 as fallback, following Density. Explicit permission grants and denials take precedence. Editing permission gives no gameplay bypass.
- A rate ceiling of `100` was suggested as a safeguard, but never approved as a requirement. Keep the ceiling decision explicit. Test large rates against the server budget, use checked arithmetic, and reject unsafe values before saving. Document the supported range and use the same validation for commands and TOML.
- Apply ordinary block loot rules to player-placed blocks too. Boosting a block that drops itself allows repeated placement and breaking for profit. Document this consequence for operators.

## IM-1. Register the module and persist rules

**Files.** Under `src/main/java/net/caramel/sphinx/`, add `modules/itemmanager/` and edit `core/ModuleRegistry.java` and `core/Permissions.java`. Follow `core/SphinxModule.java`, `core/TomlFiles.java`, and Density's command registration. Use matching packages under `src/test/java/`. Extend the existing smoke fixtures.

- [ ] Represent settings as an immutable map from item ID to a rule containing a rate, optional integer limit, and enchanting flag. Missing limits mean unlimited. Keep storage switches beside the map. Store only overrides. Derive counts from current player state, with no persistent player ledger.
- [ ] Register the module, permission, and Brigadier commands. Reuse the registry-driven switch generation and `/sphinx modules`, `status`, and `reload` handlers. Validate item IDs when the server registry is available.
- [ ] Serialize edits and reloads so a slow reload cannot overwrite a newer command. Validate the whole replacement, save edits through a temporary file and atomic replacement, then publish the new snapshot. Apply gameplay changes on the server thread. Keep Minecraft objects out of background file work.
- [ ] Apply successful edits immediately. Keep the last valid snapshot on write or reload failure. Surface the file and cause in status. Preserve invalid startup files and fail only this module. A switch change takes effect after restart.
- [ ] Put mixins in `modules/itemmanager/mixin/` and list them in `src/main/resources/sphinx.item-manager.mixins.json` as each feature lands. Register the file in `src/main/resources/fabric.mod.json`. Keep rules outside the mixin package. Disabled or failed modules register no commands and all hooks pass through. With no applicable rule, preserve vanilla and existing module behavior, including the original random sequence.
- [ ] **Unit checks.** Round-trip the example. Test missing values, zero versus reset, invalid config, failed saves, repeated edits, and permission grants and denials.
- [ ] **Live checks.** Start with an older three-module config. Save several rules, reset one limit, restart, and verify the remaining settings. Reject an unauthorized command and a malformed reload. Disable the module and verify `/im` disappears.
- [ ] **Performance check.** Use the procedure below during repeated valid edits and reloads while another player interacts with a chest.

## IM-2. Scale new loot once

**Files.** Keep generation logic and source-specific hooks under `modules/itemmanager/`. Extend the module's tests, mixin list, and server fixtures. Check the actual mapped 26.4 call sites before choosing Fabric events or mixins. The class names below are investigation starting points.

- [ ] Trace block drops, mob loot, fishing rewards, and first-time container loot through `LootTable`, including nested tables and `fill`. Check direct reward paths outside loot tables. Scale the final generated result once after Fortune, Looting, Silk Touch, and other modifiers. A diamond rule leaves Silk Touch diamond ore alone.
- [ ] For an output count `n` and rate `r`, compute `x = n × r`. Produce `floor(x)` plus one with probability `x − floor(x)`. At `0.5`, four become two, three become one or two with equal probability, and one has a 50% chance. At `1.5`, four become six. Skip extra random draws for exact results and unchanged items.
- [ ] Preserve stack components, split at legal stack sizes, and avoid unbounded allocation. For finite containers, prioritize ordinary loot before bonus quantities. Fit bonuses only into available capacity. Never overwrite stored items or reroll a reopened container. Document this capacity policy.
- [ ] Distinguish generated loot from returned possessions. Exclude player drops, death inventories, recovered equipment, spilled storage, filled shulker boxes, and other drops carrying stored contents. Exclude crafting, trades, purchases, administrative grants, and overflow. Never multiply every item entity at spawn or pickup. Leave Density's ore placement alone.
- [ ] **Unit checks.** Use controlled random draws on both sides of the rounding threshold. Check zero, one, fractions, boosted amounts, large values, stack splitting, and component preservation.
- [ ] **Live checks.** Exercise all four sources at zero, half, one, and two. Use deterministic loot fixtures for exact totals. Test nested tables, Fortune, Looting, Silk Touch, a full generated chest, repeated opening, a player's death, and breaking a filled shulker box.
- [ ] **Performance check.** Repeat identical loot rolls with no override, then with boosted output. Record generated entity counts separately from rule evaluation.

## IM-3. Enforce survival limits before items move

**Files.** Add counting, transfer decisions, and adapters under `modules/itemmanager/`. Inspect `modules/locksmith/BuyScreenHandler.java`, `ShopTransaction.java`, and `ShopInventoryOps.java`. Keep payment and stock mutations in Locksmith. Extend the existing shop tests and Item Manager fixtures.

### Count what the player holds

- [ ] Count inventory, hotbar, equipped gear, offhand, cursor, and temporary personal crafting slots once each. Avoid counting menu views of the same slot twice. Exclude chest storage, ender chests, shop displays, and result previews.
- [ ] Count a carried container's own ID. Traverse its contents only when that type's switch is enabled. An excluded outer container hides its entire subtree. Check withdrawals when contents become counted. Moving an item between counted locations keeps its total unchanged.
- [ ] Evaluate the projected net change, including items spent or replaced. Permit rearranging, using, depositing, and dropping items even above a newly lowered limit. Never scan inventories to remove excess. Apply the same rule after reconnect, reload, or return from creative. Creative grants and administrative commands are outside the survival cap.
- [ ] For a simple incoming stack, take the minimum of the offer, physical room, and remaining allowance, bounded below by zero. For swaps and containers, check every affected ID. Leave a filled container intact at its source if any counted content would breach a cap.

### Distinguish transfers from completed results

| Source | When only part fits | When nothing fits |
| --- | --- | --- |
| Ground pickup | Take what fits. Keep the remainder in the original entity. | Leave the entity alone. |
| Chest or other storage | Move what fits. Leave the rest in the source slot. | Leave the slot alone. |
| Completed craft, trade, or Locksmith purchase | Deliver what fits. Drop the remainder at the player's feet. | Drop the entire output at the player's feet. |
| Failed or cancelled transaction | No payment, stock change, or output. | Same behavior. |

- [ ] Trace `ItemEntity.playerTouch`, `AbstractContainerMenu.clicked`, quick moves, cursor transfers, result slots, and menu closure. Check regular clicks, shift-click, drag, double-click, number keys, offhand swaps, disconnects, and two players accessing the same source. Keep pickup stats, sounds, and client slot synchronization consistent with actual movement.
- [ ] Cover every survival acquisition path. Include crafting, workstation results, villager trades, fishing pickups, item-use returns such as buckets, and direct inventory awards. Leave existing stored outputs such as smelted stacks in their source slots when blocked. Deliver newly created, already-paid results through the overflow rule. Test that ingredients, recipe remainders, experience, and trade uses update exactly once.
- [ ] Stop repeated crafting immediately after the first craft with overflow, including full overflow. Do not consume ingredients for another iteration. At 14 of 16 planks, one log yields two held and two dropped. At 10 of 16, shift-crafting consumes two logs, gives six planks, drops two, and stops. At 16 of 16, one completed craft drops all four.
- [ ] Treat overflow as ordinary ground items with the original components. Other players may collect them and normal despawn applies. Apply limits on later pickup and never reroll rates. Repeated blocked pickup attempts must leave the same items in place. Do not add `/im claim`, reserved storage, or automatic redelivery.
- [ ] Integrate with Locksmith's actual purchase path. Its custom screen bypasses ordinary chest transfers. Check live stock, payment, and transaction validity before making changes. For a capped result, plan delivery and overflow together, accounting for slots freed by payment. Charge once, replace stock with payment once, deliver once, and refresh the display. Preserve the existing full-inventory rejection when the module is disabled or no relevant limit applies.
- [ ] **Unit checks.** Cover over-limit players, partial stacks, all storage combinations, nested containers, payment in the same item, and indivisible swaps. For every completed result, delivered plus dropped must equal produced. For a transfer, source decrease must equal player gain.
- [ ] **Live checks.** With 14 of 16 diamonds, take eight from a chest and then repeat from the ground in a fresh fixture. Six stay at each source. Exercise the crafting examples, a villager trade, and a shop selling five logs for two diamonds. With room for two logs, verify two delivered, three dropped, and two diamonds paid. At a zero cap, verify all five drop. With insufficient funds, verify nothing changes.
- [ ] Repeat at rates zero and two. Confirm overflow is unchanged. Reset the limit, collect the excess, and reconnect. Check a second player's pickup, disabled storage counting, filled boxes, and a failure after another player buys the last stock.
- [ ] **Performance check.** Repeat blocked pickups and rapid menu transfers with filled inventories and nested storage. Measure the no-rule path separately. Avoid per-tick inventory scans.

## IM-4. Restrict enchanting

**Files.** Add table and anvil checks under `modules/itemmanager/`, their mixin registrations, and tests. Inspect `EnchantmentMenu.slotsChanged`, `clickMenuButton`, `AnvilMenu.createResult`, and the final result pickup path.

- [ ] Use the target item's rule. With `false`, suppress enchanting table offers and reject attempts to use stale offers. Compare the anvil output against the original target. Refuse any added enchantment or increased level from a book or another item.
- [ ] Allow repairs and renames that keep the enchantments unchanged. Keep existing gear and enchanted loot intact. A sword rule leaves enchanting books available. With `true`, retain vanilla restrictions.
- [ ] Recheck before committing, including shift-click and a rule change while a menu is open. Refresh the preview. Blocked actions cost no levels, lapis, book, materials, or anvil durability.
- [ ] **Unit checks.** Compare unchanged, added, and upgraded enchantments. Check components on already enchanted gear.
- [ ] **Live checks.** Try both stations with a diamond sword before and after toggling the rule. Test books, combining swords, repairs, renames, and stale menus. Confirm Locksmith's anvil shop creation still works.
- [ ] **Performance check.** Repeat table and anvil previews and result clicks with restricted and unrestricted items.

## Verification and handoff

- [ ] Before edits, record the current revision, existing local changes, and baseline test results. Preserve unrelated work. Leave `Sentinel/`, `SafeSale/`, and `are-you-dense/` untouched. Test upgrades only on disposable copies or generated fixtures.
- [ ] For each performance check, capture server tick durations with the same profiler before and after the unit. Use the same hardware, world copy, warm-up, player count, and scripted workload. Compare the 95th percentile across repeated runs. Investigate a repeatable increase above 5% as a proposed review threshold. Report baseline noise and any intentional workload increase.
- [ ] Extend `scripts/smoke_server.py` with an `item-manager` phase and `src/testmod/java/net/caramel/sphinx/testkit/SphinxTestKit.java` with dedicated fixtures. Explicitly set the new switch in all-off and isolated-module cases. Keep test helpers out of the shipped jar.
- [ ] Run `./gradlew test` and `./gradlew clean build`. On an authorized disposable setup with Minecraft's EULA accepted, run `python3 scripts/smoke_server.py --accept-eula item-manager` after adding the phase, then the full suite with `python3 scripts/smoke_server.py --accept-eula`. Preserve the existing EULA check. Set `JAVA_HOME` to JDK 25.
- [ ] Test the release jar with Item Manager alone, with all modules, and disabled. Include LuckPerms present and absent. Verify real vanilla-client inventory synchronization, menu previews, and reconnects. A successful join alone cannot establish those behaviors.
- [ ] Update the README and mod description. Document commands, rate range, configuration, defaults, overflow, permissions, upgrade behavior, and rollback. Older builds reject unknown module switches. Before rolling back, back up settings and remove the `item-manager` switch from `sphinx.toml` if present. Keep the module file for later reuse. Keep the architecture consistent with the final design and free of implementation progress.
- [ ] Report the installable jar path, changed files, checks run, evidence, and any unverified paths or decisions. Keep changes local.
