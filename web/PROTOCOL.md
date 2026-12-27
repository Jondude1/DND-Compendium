# Table protocol, version 1

How friends' browsers play at a table that the DM's device hosts. The exact frame shapes, with
their limits, are in [`src/shared/protocol.ts`](src/shared/protocol.ts); this page says how they fit
together. Anything here that disagrees with that file is a bug in this page.

## Who does what

| Piece | Job |
| --- | --- |
| Host (Kotlin `host/` module, on the DM's device or a home server) | Owns the campaign and the rules. Checks names and PINs, seats players, sends each player only what their hero can know, asks them to choose, applies their choices through `rules`. |
| Website (`web/src/client`) | Shows the player's view, sheet, prompts, log and chat, and sends their answers. Decides nothing. |
| Relay (`web/src/server`) | Lets browsers reach a host that can't take incoming connections, such as a phone. Passes frames along after checking size, rate and shape. Stores nothing and logs no content. |

Every frame is one JSON text message with a `t` field. Unknown or malformed frames are dropped.

## Invites

The host builds an invite link to the website:

- Through a relay: `https://<site>/#/join/<ROOM>?relay=wss://<relay>`
- Straight to a host on a home server: `https://<site>/#/join/<ROOM>?host=wss://<host>/<path>`

`ROOM` is the 6-character code the relay gave the host (letters and digits, no 0, 1, I or O). The
website refuses `ws://` addresses when it is served over https, because browsers block them.

## Relay link (host to relay)

The host opens `wss://<relay>/host` and sends, within 10 seconds:

```json
{ "t": "open", "v": 1, "key": "<relay host key>" }
```

The relay answers `{ "t": "opened", "room": "K7M2QX", "secret": "…", "conns": [] }`. The host keeps
the secret. After a dropped connection it sends `open` again with `room` and `secret` to take the
same room back; players stay connected meanwhile and see `host_offline`. A room with no host is
closed after 10 minutes.

| Relay to host | Meaning |
| --- | --- |
| `{ "t": "conn", "conn": "c3", "open": true }` | A browser connected (or `false`: left). |
| `{ "t": "from", "conn": "c3", "msg": { … } }` | A player frame, already checked against the protocol. |
| `{ "t": "error", "code": "bad_key" }` | `bad_key`, `bad_room`, `bad_frame`, `too_big` or `version`. |

| Host to relay | Meaning |
| --- | --- |
| `{ "t": "to", "conn": "c3", "msg": { … } }` | Send one player one frame (1 MB at most). |
| `{ "t": "drop", "conn": "c3" }` | Disconnect that browser. |
| `{ "t": "close" }` | Close the room for everyone. |

Browsers connect to `wss://<relay>/play/<ROOM>` and first get `{ "t": "relay", "state": … }` with
`host_online`, `host_offline`, `no_room` or `busy`. The relay sends that frame again whenever the
host leaves or comes back. Player frames are limited to 16 KB and 30 at once, then 3 a second.

A host on a home server can skip the relay and take browser connections directly. The player
link is the same; there are no `relay` frames.

## Player link

### Joining

1. The browser sends `hello` with a name and either a PIN (4 to 8 digits) or the `resume` token
   from an earlier `welcome`.
2. A new name is a new player: the host keeps a slow hash of their PIN. A known name needs the
   matching PIN or resume token.
3. The host answers `welcome` (with a fresh `resume` token and, if seated, their hero) or `denied`
   (`bad_pin`, `name_taken`, `kicked`, `full`, `closed`, `version`).
4. A player with no hero yet gets `waiting` until the DM seats them. Seating or unseating sends
   `you` with their new seat.
5. If the same player connects again from somewhere else, the host drops the older connection.

The website stores only the name and resume token, never the PIN.

### Playing

| Host to player | When |
| --- | --- |
| `view` | Whenever what this player can see changes. `rev` only rises; older views are ignored. Carries the scene, the map (terrain legend from `rules`, plus `?` for unseen squares, and `seen` rows: `v` seen now, `m` only remembered), tokens, turn order and the newest 200 log lines. |
| `sheet` | Their hero changed: HP, slots, features, items (magic and attuned), spells, level and XP. |
| `prompt` | It's their choice: a turn, a reaction, a save or a stunt. Lists the legal choices; a choice with `cells` (a move, an area spell) needs a square from that list. `freeText` allows "try something". `deadline` says when the host picks for them. |
| `promptDone` | The prompt is settled (answered, timed out or no longer valid). |
| `chat`, `notice`, `bye`, `pong` | Table chat, a heads-up, the host ending the session, keep-alive reply. |

| Player to host | When |
| --- | --- |
| `answer` | `{ promptId, choice }`, with `cell: [x, y]` for a choice that lists `cells`, or `{ promptId, text }` where the prompt allows it. |
| `chat` | `ooc: true` is table talk; `false` is in-character speech the DM (or AI DM) hears. |
| `ping` | Every 25 seconds, to keep the connection open. |

## What the host must check

The website and relay can't be trusted to enforce the game, so the host:

- Accepts an `answer` only for a prompt it sent to that player's seat that is still open, and only
  a choice it listed, with a square from that choice's `cells` where it has them (or free text where
  it allowed it). A wrong pick is asked for again, as the
  design says, then built-in tactics choose.
- Sends each player a view built for their hero: no unseen squares or tokens, no hidden HP or
  rolls they couldn't know.
- Compares PINs and resume tokens in constant time, hashes PINs slowly (scrypt or similar) and
  locks a name for 10 minutes after 5 wrong PINs.
- Treats every name, chat line and free-text answer as untrusted text.

The stand-in host in [`src/sim/host.ts`](src/sim/host.ts) does all of this, and its tests in
`test/host.test.ts` are a checklist for the Kotlin host.
