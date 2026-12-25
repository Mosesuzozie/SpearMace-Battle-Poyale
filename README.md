# King's SpearMace Battle Royale  (plugin id `KingsSpearMaceBR`)

Competitive SpearMace Battle Royale for **Paper 1.21.11** (Java 21+ runtime): solo + party (max 4) matchmaking with
exclusive queue locking, randomized kits that **always** contain a Lunge III+ spear and a mace, loot chests, a shrinking
world border, native Dialog menus, FancyNpcs lobby NPCs, PracticeBotPlus practice bots, SQLite stats/rewards, and a full
admin toolset. Branding: dark red + black.

## READ THIS FIRST: honest status

| Part | Status |
|---|---|
| Queue/party/matchmaking core, team tracking, kit generator, reward calc/ledger, suspicion tracker, rate limiter | **Compiled and tested** (77 automated checks pass, see `docs/TEST_REPORT.md`) |
| Database layer (JDBC) | Compiled. **Not executed** (no SQLite driver was available in the build sandbox) |
| Everything that touches Paper (matches, border, chests, rollback, listeners, commands, dialogs, NPCs, practice) | **Written but NOT compiled and NOT run.** The sandbox could not reach any Paper repository, so there was no Paper API jar. Only a syntax-level parse check passed. Expect a few compile errors on first build and fix them. |
| `Dlg.java` (native Paper Dialog API) | Highest risk: written from my knowledge of Paper's `io.papermc.paper.dialog` API, **unverified**. All dialog API calls live in this single file. |
| FancyNpcs + PracticeBotPlus integration | Written against the **real jars you uploaded** (signatures read with `javap`), but not executed on a server. |

No JAR is shipped, because nothing here could be compiled against Paper. Build instructions: `docs/INSTALL.md`.

## Integration facts (verified from your jars)
* You uploaded **FancyNpcs 2.12.1** (not Citizens) and **PracticeBotPlus 2.1.0** (not VexBot). They are used instead.
* FancyNpcs 2.12.1 is **Java 25 bytecode**, so your server runs Java 25 and the plugin must be *compiled* with JDK 25 (output is Java 21 bytecode).
* PracticeBotPlus API: spawn/remove, difficulty (EASY/MEDIUM/HARD/HACKER), health, reach, loadout, teleport, respawn, events.
  **Not supported by it, so not offered:** custom movement speed, several bots per player. Practice "arenas" and "configs" are implemented by this plugin.
* FancyNpcs has no hologram API (FancyHolograms is separate): "holograms" are the NPC display name, multi-line via MiniMessage `<newline>`
  (**verify on your build**), live-updated every few seconds.

## Features
* Solo / Party / Practice queues behind **one lock**: a player holds at most one reservation (solo ticket, party ticket, in-match, practice). Party members cannot queue alone while the party is queued; only the leader queues; a 5th member is rejected; disconnect/leave cancels cleanly. Race conditions were stress-tested.
* Kits: guaranteed spear (Lunge >= 3 enforced even if misconfigured) + mace, random mace enchants (density/wind burst/breach/...), balanced armor/food/healing/utility/blocks/weapons with min-category rules, rarity multipliers, reroll-until-valid, final inventory verification, forced guarantees as last resort.
* Matches: countdown, per-arena border (start/final size, steps, wait, shrink time, damage), refilling loot chests with rarity tiers, kills/streaks, spectator mode, last-player/party-standing, sudden death, victory effects, rewards, stats, match history, block rollback + crash journal.
* Security: UUID everything, permission checks, teleport/gamemode/command/creative-inventory guards, illegal item scan, rate-limited dialogs/NPCs, evidence-based punishments (never one event), separate logs.
* Admin: see `docs/ADMIN.md`.

## Layout
`src/main/java/com/kings/battleroyale/{arena,matchmaking,party,player,inventory,loot,npc,practice,dialog,combat,events,rewards,statistics,security,debug,database,commands,config,listeners}`,
`src/test/java/.../TestMain.java` (no JUnit needed), `scripts/`, `libs/` (your two plugin jars), `docs/`.
