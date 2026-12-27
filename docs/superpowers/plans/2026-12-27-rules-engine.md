# Rules Engine Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** A plain Kotlin rules module that plays the watchtower fight from initiative to victory, with every number logged.

**Architecture:** `FightState` is an immutable, serializable value. `Rules.perform(state, action)` checks the action, runs a queue of small `Step` values and returns a new state plus log events. When a reaction could apply, the queue stops with a `Prompt` stored in the state, so a fight can be saved and resumed at any point, even halfway through a move.

**Tech Stack:** Kotlin 2.2.21 (JVM target 17), kotlinx-serialization-json 1.9.0, kotlin-test on JUnit 5, Gradle wrapper 8.14.

**Spec:** `docs/superpowers/specs/2026-12-27-campaign-app-design.md`

## Global Constraints

- 2024 rules, SRD 5.2.1 only. No content from paid books.
- The `rules` module has no Android, UI, network or AI dependency.
- Same state + same action = same result. All randomness comes from `Dice`, whose state is stored in `FightState`.
- Every roll in the log carries its dice, its modifiers and the reasons for advantage or disadvantage.
- An illegal action never changes state; it returns a plain-English reason.
- Only the DM's chair can overrule, rule on stunts or change house rules. A player can't, even when the DM is an AI.
- House rules are data in `FightState`, set by the DM and applied to everyone.

## Review Focus

- A Large creature (2x2 squares) moving through gaps, being surrounded or being covered: it never overlaps a wall or another creature.
- A creature dropped or knocked prone halfway through its own move by an opportunity attack: the move stops there.
- Healing a hero at 0 HP on another creature's turn: they wake prone, keep their place in the order, and their death saves reset.
- The caster of a concentration spell drops: every effect of that spell ends at once, on every target.
- The app is closed while a reaction prompt is open: the loaded fight still has the prompt, and the answer gives the same result.

---

### Task 1: Project and dice

**Files:** Create `settings.gradle.kts`, `build.gradle.kts`, `rules/build.gradle.kts`, `rules/src/main/kotlin/compendium/rules/Dice.kt`; Test `rules/src/test/kotlin/compendium/rules/DiceTest.kt`

**Interfaces — Produces:**
- `data class DiceExpr(count, sides, bonus)`; `DiceExpr.parse("2d6+3")`; `average: Double`
- `enum RollMode { NORMAL, ADVANTAGE, DISADVANTAGE }`; `RollMode.of(advantage: Boolean, disadvantage: Boolean)`
- `class Dice(state: Long, loaded: List<Int>)`: `die(sides)`, `d20(mode, lucky): D20`, `roll(expr, crit): Rolled`. `loaded` values are used first; that is how tests and DM overrules set a roll.

- [x] Tests: same seed gives the same 100 rolls; 60,000 d6 rolls land between 9,500 and 10,500 per face; `parse("2d6+3") == DiceExpr(2,6,3)`; advantage keeps the high die, disadvantage the low; both together is a single normal die; a critical hit doubles dice, not the bonus; a lucky creature rerolls a 1 once.
- [x] Run `./gradlew :rules:test`, see it fail, implement, see it pass, commit.

### Task 2: Map, cover, light and paths

**Files:** Create `Grid.kt`, `Paths.kt`; Test `GridTest.kt`, `PathsTest.kt`

**Interfaces — Produces:**
- `Cell(x, y)`; `Area(origin: Cell, side: Int)` with `cells`, `distanceTo(other): Int` in feet (diagonals cost 5)
- `BattleMap.parse(rows: List<String>, light: List<String>)`; legend `.` open, `,` difficult, `#` wall, `o` low cover (half, difficult), `H` high cover (three-quarters, impassable)
- `BattleMap.cover(from: Area, to: Area, bodies: Set<Cell>): Cover`; `lightAt(cell): Light`
- `Paths.reachable(map, mover: Area, budget: Int, crawl: Boolean, occupancy: (Cell) -> Passage): Map<Cell, Route>`

- [x] Tests: a full wall gives total cover both ways; a low wall gives half (+2), high cover three-quarters (+5); a body in the way gives half; no squeezing diagonally past a wall corner; difficult terrain costs 10 ft a square; crawling adds 5 ft a square; a 2x2 creature can't enter a one-square gap; nobody can end a move in an occupied square.
- [x] Red, green, commit.

### Task 3: Turns, movement and opportunity attacks

**Files:** Create `Model.kt`, `Fight.kt`, `Rules.kt`, `Engine.kt`; Test `TurnsTest.kt`

**Interfaces — Produces:** `StatBlock`, `Combatant`, `FightState`, `TurnState`, `Action` (sealed), `Step` (sealed), `Prompt` (sealed), `Event` (sealed), `Rules.start(setup, seed)`, `Rules.whyNot(state, action): String?`, `Rules.perform(state, action): Outcome(state, events)`.

- [x] Tests: initiative sorts high to low and ties go to the higher Dexterity; one action, one bonus action and one reaction per round; Dash adds Speed; Disengage stops opportunity attacks; leaving reach prompts the enemy, and declining changes nothing; a creature dropped or knocked prone during a move stops there; standing up costs half Speed.
- [x] Red, green, commit.

### Task 4: Attacks, damage and dying

**Files:** Modify `Engine.kt`; Create `Sight.kt`, `Forecast.kt`; Test `AttackTest.kt`, `DyingTest.kt`

**Interfaces — Produces:** `Forecast.attack(state, attackerId, attackName, targetId, from): AttackForecast(mode, needed, hitChance, averageDamage, reasons)`, used by the screen and by tactics.

- [x] Tests: natural 20 hits and doubles dice, natural 1 misses; Champion crits on 19; long range, a nearby enemy, prone and unseen targets change the roll mode as the rules say; Pack Tactics and Aura of Authority (10 ft, off when the captain is incapacitated); Sneak Attack once per turn with its three conditions; Graze, Vex and Slow masteries; poison resistance halves; monsters die at 0 HP; heroes fall unconscious; death saves with 1, 20, damage at 0 HP and critical hits; massive damage; the forecast's hit chance matches 20,000 rolled attacks within 1.5 points.
- [x] Red, green, commit.

### Task 5: Spells and class features

**Files:** Create `Spells.kt`, `Content.kt`; Modify `Engine.kt`; Test `SpellsTest.kt`, `FeaturesTest.kt`

- [x] Tests, spells: one slot spell per turn; Magic Missile always hits and Shield stops it; Shield turns a hit into a miss; Scorching Ray fires three rays; Shatter hits friends too and halves on a save; Misty Step ignores opportunity attacks; Potent Cantrip deals half on a miss; Ray of Frost slows by 10 ft; Bless adds 1d4 to attacks and saves on up to three allies; Shield of Faith +2 AC; Guiding Bolt gives the next attack advantage; Healing Word and Cure Wounds add 2 + slot level (Disciple of Life); Spiritual Weapon attacks again on later turns; Concentration DC is 10 or half the damage; losing it ends every effect of the spell.
- [x] Tests, features: Second Wind, Action Surge (not for spells), Remarkable Athlete, Cunning Action, Steady Aim, Hide (DC 15 and needs cover), Preserve Life (up to half HP), Divine Spark.
- [x] Red, green, commit.

### Task 6: Stunts, overrules, undo and saving

**Files:** Create `History.kt`; Modify `Engine.kt`; Test `TableTest.kt`

**Interfaces — Produces:** `Action.Stunt(description, skill, dc, effect, target)`, `Action.Overrule(change)`, `History(state)` with `perform`, `undo`, `events`; `FightState.toJson()` / `FightState.fromJson(text)`.

- [x] Tests: a player's chair can't overrule or rule on a stunt; flanking and brutal criticals work only when the DM's house rules turn them on; a stunt rolls the named skill against the DC and applies its effect only on success; an overrule changes HP, position or a condition and is marked in the log; a loaded roll is used next; undo returns the exact earlier state; a fight saved with a prompt open loads equal and answers the same.
- [x] Red, green, commit.

### Task 7: Built-in tactics and 1,000 fights

**Files:** Create `Tactics.kt`; Test `ThousandFightsTest.kt`; Create `.github/workflows/rules.yml`

**Interfaces — Produces:** `Tactics.choose(state): Action`, always legal, for a turn or a prompt.

- [x] Tests: 1,000 seeded fights each end within 30 rounds; after every action the state passes `Invariants.check` (no overlaps, nobody in a wall, HP between 0 and max, no negative slots, at most one concentration, the dead never act); no tactics choice is ever illegal; both sides win some fights; 1,000 fights finish in under 60 seconds. `ChaosTest` adds 400 fights of random actions and DM meddling, with saves and reloads.
- [x] Red, green, commit. The workflow runs `./gradlew :rules:test` on every push.
