# DND Compendium: design

Approved direction: a native Android virtual tabletop (Kotlin, Compose) with the
tools people expect from Foundry VTT, 2024 rules (SRD 5.2.1), whole campaigns with
their own database, played solo with AI or with friends who join from a website.

## Goals

- Plan and play a whole campaign, solo or with friends.
- Whoever is DM makes the rules. When the DM is an AI, the player follows its rules.
- Any of the twelve classes, with leveling and magic items.
- The world stays straight: people, places, quests, items and promises carry over.
- Both chairs are real: DM against an AI party, or a player with an AI DM.
- Every number can be trusted: the app rolls it and shows the math.
- AI heroes have a personality, a goal and a flaw.

## What would make it a failure

- The story contradicts itself.
- The AI breaks a rule, invents a result or forgets who is hurt.
- AI turns are too slow, or the AI party plays the game by itself.
- An AI character acts on something it could not know.

## The rules own the fight

1. The app lists legal moves for whoever is acting.
2. The seat (a person or an AI) picks one.
3. A pick that is not legal is asked for once more, then built-in tactics choose.
4. The app rolls, applies the result and logs every number with its reasons.

Reactions pause the turn and ask the seat that owns them. "Try something" stunts
are ruled by the DM as an ability check, a DC and one effect from a fixed set:
move, knock prone, give advantage or disadvantage, deal small damage, or change
the terrain. The DM can overrule any roll, HP total, position or condition, and
can undo the last step. Players cannot, even when the DM is an AI.

## The campaign database is the only source of truth

- Holds heroes, people, places, quests, items, facts (and who knows them) and a
  timeline of every scene, roll, choice and change.
- The AI never writes to it. It proposes changes; the app checks each one against
  what is already true, saves it and links it to the moment it happened.
- Before each AI turn the app looks up only what matters to the scene.
- Supports rewind, backup files and an automatic backup before each update.

## Parts

| Part | Job |
| --- | --- |
| `rules` | Dice, turns, movement and combat. Plain Kotlin, no Android or AI code |
| content | Heroes, monsters, spells and maps as data |
| seats | AI briefings, move lists, answer checks, built-in tactics |
| campaign | The database, change checks, lookups, recaps, rewind, backups |
| app | Screens, map, dice, settings, updater |

## Character manager (Jon confirmed these on Dec 27)

- Full hero sheets that also track companions, custom projects and infusions. A companion has its own small sheet
  and acts in fights. The Artificer isn't in the free rules, so infusions come in as custom content.
- Plain-language updates: "I drank my last potion and gained 40 gold" becomes a list of proposed sheet changes.
  The player confirms them, and the campaign database checks and saves them like any other change.
- A session scribe that writes up each session from the timeline, with names, loot, promises and open questions.
- A roll log for every die, with the math.
- Items the DM invents, including one-use items and decks that draw a random event.

## Group play

The DM's device hosts; friends join from a static website with an invite, a name and
a PIN. The host decides everything and sends each player only what their hero can
know. The hosting code is plain Kotlin, so it can move to a home server later.

## First fight

Four level 3 heroes (Champion fighter, Thief rogue, Life cleric, Evoker wizard)
against a hobgoblin captain, two hobgoblin warriors and a dire wolf in a ruined
watchtower at night.

Left for later: Ready, grappling, shoving, mounted combat, multiclassing.

## Releases

Public repo, GitHub Actions on every push to main, one GitHub Release per build,
one permanent signing key, and an updater inside the app. Android 10 and newer.
