# Rules engine

Plain Kotlin. It knows the 2024 rules (SRD 5.2.1) and nothing about screens, networks or AI.

```kotlin
var fight = Content.watchtower(seed = 1).state          // or Rules.start(map, combatants, seed, house)

val outcome = Rules.perform(fight, Action.Attack("Greatsword", "dire-wolf"), Chair.PLAYER)
outcome.problem                                          // null, or a sentence saying why it isn't allowed
fight = outcome.state                                    // a new value; the old one is untouched
outcome.events.map { e -> e.sentence { fight[it].name } } // the log, with the math
```

## What a screen or seat needs

| To | Use |
| --- | --- |
| Know who chooses next | `fight.deciding`, and `fight.prompt` if it's a reaction |
| Answer a reaction | `Action.React(true or false)` |
| Show where a creature can move | `fight.reachable()`: square to route and cost in feet |
| Show hit chance before committing | `Forecast.attack(fight, attacker, weapon, target)`, or `Forecast.strike` for spells |
| Grey out a button and say why | `Rules.whyNot(fight, action, chair)` |
| Draw what one creature can see | `fight.sees(viewer, target)`, `map.lightAt(cell)`, `map.cover(from, to)` |
| Let the computer take a seat | `Tactics.choose(fight)`, always legal |
| Undo | `History(fight)`: `perform`, `undo`, `events` |
| Save | `fight.toJson()`, `FightState.fromJson(text)`, at any moment |

## Who can do what

`Chair.DM` can use `Action.Overrule` (HP, position, conditions, the next rolls, house rules) and rule on
`Action.Stunt`. `Chair.PLAYER` can't, even when the DM is an AI. The engine doesn't know who controls which
hero, so the host must check that a player only acts for their own.

## Choices made where the rules leave room

- Three-quarters cover is enough to hide behind. Hiding ends if an enemy has a clear look as any turn ends.
- Cover on the grid: lines run from the attacker's square to the target's center and corners. Walls that stop
  1 or 2 of the 5 give half cover, 3 or 4 give three-quarters, and all 5 give total.
- A Spiritual Weapon attacks from its own square, so prone and cover are judged from there.
- Someone stopped partway through an ally's space ends in the nearest free square.
- On ties for initiative, the higher Dexterity goes first.

## Not in yet

Ready, grappling, shoving, two-weapon fighting, mounted combat, swapping initiative (the Alert feat), ammunition
counts, potions and other items, short and long rests, and everything beyond the four level 3 heroes.
