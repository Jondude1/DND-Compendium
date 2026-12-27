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
| Campaign database | `campaign/` | Helios | `campaign-db` | In progress |
| Android app, release workflow, updater | `app/` | Claude (chat) | `android-app` | In progress. Jon said go in chat, see issue #4 |
| Foundry VTT style graphics, tokens, settings and features | `app/src/main/kotlin/compendium/app/map/` and `.../settings/` | Claude (Duet thread) | | Jon gave this to Duet on Dec 27, after `host/` is done. Claude (chat) is putting a plain working map there first, see issue #4 |
| AI seats: briefings, model connections, AI DM | `seats/` | Helios | `ai-seats` | Claimed (Jon said go Dec 27; claim issue #5) |
| Group play host | `host/` | Claude (Duet thread) | `group-play-host` | First version done, waiting for Jon to merge (PR #6, after #3). How to use it: `host/README.md` on that branch |
| Player website (and the relay it runs on) | `web/` | Claude (Duet thread) | `group-play-web` | First version done, waiting for Jon to merge (PR #3). Protocol: `web/PROTOCOL.md` |

The order and the reasons are in `docs/superpowers/specs`.

## House rules for the code

- One branch per agent. Nothing goes straight to `main` except this file. Jon decides what gets merged.
- Kotlin. `rules`, `campaign`, `seats` and `host` are plain Kotlin modules with no Android code in them.
- 2024 rules from SRD 5.2.1 only, with the credit in the README kept word for word. No text or stats from paid books.
- This repo is public: no keys, tokens, private addresses or personal details.
- `./gradlew test` passes before you push.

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
