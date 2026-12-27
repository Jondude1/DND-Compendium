# Player website and relay

Friends join a DND Compendium table from a browser: they open the invite the DM's app shares,
pick a name and a PIN, and play their hero. The DM's device stays in charge of everything; see
[PROTOCOL.md](PROTOCOL.md).

| Folder | What it is |
| --- | --- |
| `src/client` | The website: map, initiative, prompts, story log, hero sheet, chat, display settings, "new version" bar |
| `src/server` | The relay, for hosts that can't take incoming connections (a phone) |
| `src/shared` | The protocol, as checked schemas used by all three |
| `src/sim` | A stand-in host with a tiny scripted scene, for trying the site and for tests. Not the rules engine |

## The map

Players can zoom (buttons or the mouse wheel), drag to pan, and measure with the ruler, which
counts every square as 5 feet the way the rules do. Squares a hero saw before but can't see now
are dimmed. The Settings tab turns the grid, token names, high contrast, remembered areas and
animation on or off; those choices stay in that browser.

## Try it locally

Needs Node 22.

```sh
cd web
npm ci
npm run dev:client      # the website on http://localhost:5173
npm run sim             # a local relay and the stand-in host; prints an invite link to open
```

## Checks

`npm run check` runs the type check, the tests and both builds. `npm run e2e` (after
`npx playwright install chromium` and `npm run build:client`) plays the site at phone and tablet
sizes in portrait and landscape, checks that nothing scrolls sideways and that buttons are big
enough to tap, and saves screenshots. The **Player website** workflow
runs the same on every pull request and push that touches `web/`.

## Releases

Every push to `main` that touches `web/`, once its checks pass:

- **Website:** published to GitHub Pages. Each build writes `version.json`; open pages check it
  every few minutes and show a "new version, reload" bar. One-time setup: in the repository's
  Settings, Pages, set Source to **GitHub Actions**. Until then the workflow skips this step and
  says so.
- **Relay:** built as the container image `ghcr.io/<owner>/dnd-compendium-relay` (tags `latest`
  and the commit). A server running it with Watchtower updates itself within minutes.

### Running the relay

The relay needs HTTPS in front of it (browsers on the Pages site can only open `wss://`), so put it
behind a tunnel or reverse proxy you already use.

```yaml
services:
  relay:
    image: ghcr.io/<owner>/dnd-compendium-relay:latest
    restart: unless-stopped
    environment:
      RELAY_HOST_KEY: ${RELAY_HOST_KEY}          # long random string; the DND Compendium app needs the same
      ALLOWED_ORIGINS: https://<owner>.github.io # optional: only this site may join
    ports: ["8080:8080"]
    labels: ["com.centurylinklabs.watchtower.enable=true"]
  watchtower:
    image: containrrr/watchtower
    restart: unless-stopped
    command: --label-enable --interval 300
    volumes: ["/var/run/docker.sock:/var/run/docker.sock"]
```

| Variable | Meaning |
| --- | --- |
| `RELAY_HOST_KEY` | Required, 16 characters or more. Only hosts that send it can open rooms. Never commit it. |
| `ALLOWED_ORIGINS` | Comma-separated browser origins allowed to join. Empty allows any. |
| `PORT` | Default 8080. |

New container images on GHCR start out private. Make the package public in its settings, or give
Watchtower a read-only token, so the server can pull it.

The relay keeps rooms in memory only: restarting it closes open rooms, and hosts open new ones.
