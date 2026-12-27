# Group play host

Plain Kotlin that lets friends play from the website (`web/`). It runs on the DM's device, or later on
a home server, and keeps the DM's device in charge: it checks who people are, seats them, sends each
player only what their hero can know, asks them to choose from legal actions, and hands their picks
to the app. It never rolls dice or changes a fight; `rules` does that.

The frames it speaks are in `web/PROTOCOL.md`.

```kotlin
val thread = Executors.newSingleThreadScheduledExecutor()          // the host's own thread
val scheduler = Scheduler { ms, task -> val f = thread.schedule(task, ms, MILLISECONDS); { f.cancel(false) } }
val link = RelayLink("wss://relay.example", relayKey, thread, scheduler)
val host = GroupHost("The Watchtower", link, seats, HostSettings(), scheduler, listener = object : HostListener {
    override fun onAction(seat: Seat, action: Action, byTactics: Boolean) {
        val outcome = Rules.perform(fight, action, Chair.PLAYER)   // the app performs it
        fight = outcome.state
        host.showFight(fight, outcome.events)                       // and shows the result
    }
    override fun onStunt(seat: Seat, words: String) { /* the DM or AI DM rules on it as Action.Stunt */ }
})
link.host = host
link.onRoom = { room, secret -> /* save both; invite: https://<site>/#/join/$room?relay=wss://relay.example */ }
thread.execute { link.start() }
```

| To | Use |
| --- | --- |
| Show a fight after every change | `showFight(state, events)` |
| Show a scene outside a fight | `showScene(title, text)`, `narrate(text, who)` |
| Ask a seat anything else | `ask(seatId, title, choices) { answer -> }` |
| Seat, unseat or remove a player | `seat(playerId, seatId)`, `kick(playerId)` |
| Save players with the campaign | `players.all` (hashes only), then `PlayerBook(records)` |
| See who is connected | `connected()` |

## Choices made

- **What a hero knows:** what they see, plus what standing allies see (`HostSettings.sharedVision`).
  Squares once seen stay on the map. Foes out of sight, their moves and their hiding rolls are left
  out, and unseen creatures are "Someone" in the log. Foes' HP shows as a word: unhurt, hurt,
  bloodied, down.
- **Turns:** a player gets the legal choices for their hero, each checked with `Rules.whyNot`.
  Moves and area spells come with the squares allowed. A wrong pick is asked for once more, then
  `Tactics.choose` picks, as the design says. So does running out of time (`turnSeconds`, 120 by
  default). Free text goes to the DM as a stunt.
- **Joining:** PINs are hashed with PBKDF2 (120,000 rounds), resume tokens with SHA-256, both
  compared in constant time. Five wrong PINs lock a name for 10 minutes. A new sign-in moves the
  player off their old connection.
- **Threads:** `GroupHost` isn't thread-safe; `RelayLink` delivers everything on the thread it's given.
- **Android:** the only network library is OkHttp, which works on Android and the JVM.

## Checks

`./gradlew :host:test`. `LiveRelayTest` also plays through a real relay when `LIVE_RELAY_URL` and
`LIVE_RELAY_KEY` are set; otherwise it is skipped.

## Not in yet

Taking browser connections directly on a home server (only the relay link exists), DM controls on
the phone's screen (the app's part), and character sheets beyond what the fight knows (class name,
species and magic items come from the campaign once it has them).
