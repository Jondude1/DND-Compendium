/**
 * `npm run sim`: starts a local relay (unless RELAY_URL is set) and the demo host, then prints an
 * invite link for the website running under `npm run dev:client`.
 */
import { randomBytes } from "node:crypto";
import { createRelay } from "../server/relay.js";
import { DemoHost } from "./host.js";

const site = process.env.SITE_URL ?? "http://localhost:5173/";
let relayUrl = process.env.RELAY_URL;
let hostKey = process.env.RELAY_HOST_KEY;

if (!relayUrl) {
  hostKey = randomBytes(24).toString("base64url");
  const relay = createRelay({ hostKey, version: "dev" });
  await new Promise<void>((r) => relay.server.listen(8080, r));
  relayUrl = "ws://localhost:8080";
  console.log(`Local relay on ${relayUrl}`);
}
if (!hostKey) {
  console.error("Set RELAY_HOST_KEY to use a remote relay.");
  process.exit(1);
}

const host = new DemoHost({ relayUrl, hostKey });
const room = await host.start();
const invite = new URL(site);
invite.hash = `/join/${room}?relay=${encodeURIComponent(relayUrl)}`;
console.log(`Room ${room}. Open this invite in a browser:\n  ${invite.toString()}`);
