# AI seats and campaigns in the app: build plan

**Goal:** a real model can hold any computer seat in a fight, the AI DM can rule on stunts, and every game lives in the campaign database.

**Spec:** `docs/superpowers/specs/2026-12-27-campaign-app-design.md`. **Asked first in:** issue #12.

**Where:** only `app/`. It uses `rules/`, `seats/` and `campaign/` as they are. `map/` and `settings/` belong to Duet and are not touched.

## Rules for all of it

- Keys are encrypted with the phone's own keystore, left out of backups, never logged and never shown again.
- A Claude key is only ever sent to `https://api.anthropic.com`. Plain `http` is only allowed to an address on your own network.
- A model never decides what is legal. It picks from a list the rules engine has already checked, and its pick is checked again.
- A model sees only what its side can see.
- If a model is slow, offline or wrong twice, the built-in tactics play on and the screen says so.
- The app works with no model at all.

## Parts

1. **`ai/Connection.kt`, `ai/Web.kt`, `ai/Models.kt`** — a connection is a Claude key or an OpenAI-style server. `Models.ask(label, system, prompt, schema)` returns the words or a plain reason it failed. `Models` is also the `ModelClient` that `seats/` asks for.
   Claude calls: `anthropic-version: 2026-10-21`, no temperature, low effort, room for thinking in `max_tokens`, `output_config.format` for the shape. Opus 5.6 and Sonnet 5.6 don't promise the shape, so every reply is read leniently and checked. If a server refuses the shape or the effort, ask again without them.
2. **`ai/Choices.kt`** — every sensible legal choice for whoever is deciding, in words, each with the one or two actions it takes.
3. **`ai/FightMind.kt`** — briefing (`seats/`), battlefield, choices, answer `{choice, say}`, one retry, then `Tactics`.
4. **`table/Table.kt`** — thinking happens off the screen's thread and survives turning the phone. An answer for an older moment is dropped.
5. **`ai/StuntJudge.kt`** — the player describes a stunt, the AI DM sets skill, DC and effect, the player takes it or leaves it. Asking the same thing again in the same turn gets the same ruling.
6. **`table/Campaigns.kt`** — a folder per campaign: `campaign.json` (the same file `CampaignStore` writes; the app writes it itself, because `CampaignStore` needs calls that Android 14 and older don't have), `seats.json`, `fight.json`. A finished fight goes into the database once, when you leave it. The one fight saved by older versions moves into its own campaign.
7. **Screens** — home lists campaigns, a campaign page shows the story so far and who plays each seat, and an AI page adds and tests connections.
8. **Emulator run** — a small fake model server on the build machine plays the seats, so GitHub checks the whole path without a key.

## What could go wrong, and the test for it

- The DM undoes while a model is thinking: the late answer must not be played.
- A model answers with prose around its JSON, a number that isn't on the list, or nothing.
- A hidden hero must not appear in what the AI DM's creatures are told.
- The app is killed after a fight ends but before you leave it: the fight is still recorded exactly once.
- A key saved on an old phone can't be read on a new one: say so and ask for it again.
