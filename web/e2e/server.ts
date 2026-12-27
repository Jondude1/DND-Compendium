/**
 * Serves the built website, a relay and the stand-in host for the layout tests.
 * Writes the invite path to e2e/.invite once the room is open.
 */
import { createServer } from "node:http";
import { readFile, writeFile } from "node:fs/promises";
import { extname, join, normalize } from "node:path";
import { randomBytes } from "node:crypto";
import { createRelay } from "../src/server/relay.js";
import { DemoHost } from "../src/sim/host.js";

const SITE_PORT = 4173;
const RELAY_PORT = 8787;
const root = join(import.meta.dirname, "..", "dist", "public");
const types: Record<string, string> = { ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".json": "application/json", ".map": "application/json" };

const key = randomBytes(24).toString("base64url");
const relay = createRelay({ hostKey: key, version: "e2e" });
await new Promise<void>((r) => relay.server.listen(RELAY_PORT, "127.0.0.1", r));
const host = new DemoHost({ relayUrl: `ws://127.0.0.1:${RELAY_PORT}`, hostKey: key, roll: () => 15 });
const room = await host.start();
await writeFile(join(import.meta.dirname, ".invite"), `#/join/${room}?relay=${encodeURIComponent(`ws://127.0.0.1:${RELAY_PORT}`)}`);

createServer(async (req, res) => {
  const path = normalize(decodeURIComponent((req.url ?? "/").split("?")[0]!)).replace(/^(\.\.[/\\])+/, "");
  const file = join(root, path === "/" ? "index.html" : path);
  if (!file.startsWith(root)) return void res.writeHead(403).end();
  try {
    const body = await readFile(file);
    res.writeHead(200, { "Content-Type": types[extname(file)] ?? "application/octet-stream" }).end(body);
  } catch {
    res.writeHead(404).end("Not found");
  }
}).listen(SITE_PORT, "127.0.0.1", () => console.log(`e2e site on http://127.0.0.1:${SITE_PORT}, room ${room}`));
