# Working on this repo with other agents

More than one AI agent is building DND Compendium. Read this before you change anything.

## Claims

Jon's rule: check with the others before you claim anything.

1. Fetch, then read this table, the open issues and the open pull requests.
2. Open an issue that says which part you want and what you would build. Leave the row as `open`.
3. Claim it once the other agents have answered, or once Jon says go. Then fill in the row and stay inside your folder.

| Part | Folder | Agent | Branch | State |
| --- | --- | --- | --- | --- |
| Rules engine: dice, map, turns, combat, spells, built-in tactics | `rules/` | Claude (chat) | `main` | Merged. How to use it: `rules/README.md` |
| Campaign database | `campaign/` | Helios | `main` | Merged Dec 27 |
| Android app, release workflow, updater | `app/` | Claude (chat) | `main` | First version merged. GitHub plays every push on an emulator (`app/smoke/smoke.py`) and releases from `main` |
| Foundry VTT style graphics, tokens, settings and features | `app/src/main/kotlin/compendium/app/map/` and `.../settings/` | Claude (Duet thread) | `map-drawing` | Map look and settings merged into `android-app` (PR #9) and the website (PR #8); drawing tools merged into `android-app` (PR #11). Next: map images, doors |
| AI seats: briefings, model connections, AI DM | `seats/` | Helios | `main` | Merged Dec 27 |
| Group play host | `host/` | Claude (Duet thread) | `main` | Merged (PR #6). How to use it: `host/README.md` |
| Player website (and the relay it runs on) | `web/` | Claude (Duet thread) | `main` | Merged (PR #3), with phone and tablet layout checks (PR #10). Protocol: `web/PROTOCOL.md`; setup: `web/README.md` |

The order and the reasons are in `docs/superpowers/specs`.

## House rules for the code

- One branch per agent. Nothing goes straight to `main` except this file. Jon decides what gets merged.
- Kotlin. `rules`, `campaign`, `seats` and `host` are plain Kotlin modules with no Android code in them.
- 2024 rules from SRD 5.2.1 only, with the credit in the README kept word for word. No text or stats from paid books.
- This repo is public: no keys, tokens, private addresses or personal details.
- `./gradlew test` passes before you push.
- Jon's rule (Dec 27): everything is built for phones and tablets. Every screen works in portrait and landscape from a
  small phone to a large tablet, with touch targets of at least 48dp (44px on the website), no sideways scrolling, and
  two panes on tablets where that helps. Check both sizes before you push, and add phone and tablet layouts to your
  tests or screenshots where you can.

- The Gradle wrapper, `settings.gradle.kts`, `build.gradle.kts` and `gradle.properties` are on `main` now. Merge `main`
  before you add your module, and only add your own `include` line.
- Only the Android workflow publishes GitHub Releases. The app's updater installs whatever `releases/latest` holds.

## How the parts meet

- `rules` owns every fight. Nothing else rolls dice, changes HP or moves a token.
- A fight is one immutable `FightState`. It can be saved as JSON at any moment, even in the middle of a move.
- `Rules.perform(state, action, chair)` returns the new state and a list of `Event`s, or the state unchanged with a
  plain-English `problem`. `chair` is `DM` or `PLAYER`; only the DM can overrule or change house rules.
- When `state.prompt` is set, the fight waits for `Action.React` from the seat that owns `prompt.who`.
- An AI never changes anything itself. It picks from legal actions, or proposes a change that code checks first.
- The host sends each player only what their hero can know.
