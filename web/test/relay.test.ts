import { afterEach, describe, expect, it } from "vitest";
import type { Relay } from "../src/server/relay.js";
import { createRelay } from "../src/server/relay.js";
import { Client, KEY, openRoom, startRelay } from "./helpers.js";

let relay: Relay | undefined;
afterEach(async () => {
  await relay?.close();
  relay = undefined;
});

async function setup(extra = {}) {
  const r = await startRelay(extra);
  relay = r.relay;
  return r;
}

describe("relay", () => {
  it("refuses to start without a proper host key", () => {
    expect(() => createRelay({ hostKey: "short", version: "x" })).toThrow(/host key/);
  });

  it("serves health and version", async () => {
    const { http } = await setup();
    expect(await (await fetch(`${http}/healthz`)).json()).toEqual({ ok: true, rooms: 0 });
    expect(await (await fetch(`${http}/version`)).json()).toEqual({ version: "test", protocol: 1 });
    expect((await fetch(`${http}/nope`)).status).toBe(404);
  });

  it("turns away a host with the wrong key", async () => {
    const { url } = await setup();
    const host = new Client(`${url}/host`);
    await host.opened();
    host.send({ t: "open", v: 1, key: "wrong-key-wrong-key" });
    expect(await host.next()).toEqual({ t: "error", code: "bad_key" });
    expect((await host.closed).code).toBe(4400);
    expect(relay!.roomCount()).toBe(0);
  });

  it("closes a host that never says open", async () => {
    const { url } = await setup({ openTimeoutMs: 100 });
    const host = new Client(`${url}/host`);
    await host.opened();
    expect((await host.closed).code).toBe(4408);
  });

  it("passes frames both ways between a player and the host", async () => {
    const { url } = await setup();
    const { host, room } = await openRoom(url);
    expect(room).toMatch(/^[A-HJ-NP-Z2-9]{6}$/);

    const p = new Client(`${url}/play/${room}`);
    await p.opened();
    expect(await p.next()).toEqual({ t: "relay", state: "host_online" });
    const conn = await host.next();
    expect(conn).toMatchObject({ t: "conn", open: true });

    p.send({ t: "hello", v: 1, name: "Jess", pin: "1234" });
    expect(await host.next()).toEqual({ t: "from", conn: conn.conn, msg: { t: "hello", v: 1, name: "Jess", pin: "1234" } });

    host.send({ t: "to", conn: conn.conn, msg: { t: "pong", n: 7 } });
    expect(await p.next()).toEqual({ t: "pong", n: 7 });

    p.close();
    expect(await host.next()).toEqual({ t: "conn", conn: conn.conn, open: false });
  });

  it("accepts room codes in lower case", async () => {
    const { url } = await setup();
    const { room } = await openRoom(url);
    const p = new Client(`${url}/play/${room.toLowerCase()}`);
    await p.opened();
    expect(await p.next()).toEqual({ t: "relay", state: "host_online" });
  });

  it("drops malformed and unknown player frames instead of passing them on", async () => {
    const { url } = await setup();
    const { host, room } = await openRoom(url);
    const p = new Client(`${url}/play/${room}`);
    await p.opened();
    await host.next(); // conn
    p.send("not json");
    p.send({ t: "overrule", hp: 999 });
    p.send({ t: "hello", v: 1, name: "<b>x</b>", pin: "1234" });
    expect(await host.quiet()).toBe(true);
  });

  it("closes a player who sends a frame that is too big", async () => {
    const { url } = await setup();
    const { room } = await openRoom(url);
    const p = new Client(`${url}/play/${room}`);
    await p.opened();
    p.send({ t: "chat", text: "x".repeat(20_000) });
    expect((await p.closed).code).toBe(1009);
  });

  it("stops passing frames from a player who floods", async () => {
    const { url } = await setup();
    const { host, room } = await openRoom(url);
    const p = new Client(`${url}/play/${room}`);
    await p.opened();
    await host.next();
    for (let i = 0; i < 100; i++) p.send({ t: "ping", n: i });
    let got = 0;
    while (!(await host.quiet(150))) got++;
    expect(got).toBeGreaterThanOrEqual(30);
    expect(got).toBeLessThan(40);
  });

  it("tells a player when a room doesn't exist", async () => {
    const { url } = await setup();
    const p = new Client(`${url}/play/ZZZZZZ`);
    await p.opened();
    expect(await p.next()).toEqual({ t: "relay", state: "no_room" });
    expect((await p.closed).code).toBe(4404);
  });

  it("turns players away when the room is full", async () => {
    const { url } = await setup({ maxConns: 1 });
    const { room } = await openRoom(url);
    const a = new Client(`${url}/play/${room}`);
    await a.opened();
    const b = new Client(`${url}/play/${room}`);
    await b.opened();
    expect(await b.next()).toEqual({ t: "relay", state: "busy" });
    expect((await b.closed).code).toBe(4429);
  });

  it("only lets allowed origins join when a list is set", async () => {
    const { url } = await setup({ allowedOrigins: ["https://good.example"] });
    const { room } = await openRoom(url);
    const bad = new Client(`${url}/play/${room}`, { Origin: "https://evil.example" });
    await expect(bad.opened()).rejects.toThrow(/403/);
    const good = new Client(`${url}/play/${room}`, { Origin: "https://good.example" });
    await good.opened();
  });

  it("keeps players connected while the host reconnects with its secret", async () => {
    const { url } = await setup();
    const { host, room, secret } = await openRoom(url);
    const p = new Client(`${url}/play/${room}`);
    await p.opened();
    await p.next(); // host_online
    const { conn } = await host.next();

    host.close();
    expect(await p.next()).toEqual({ t: "relay", state: "host_offline" });

    const wrong = new Client(`${url}/host`);
    await wrong.opened();
    wrong.send({ t: "open", v: 1, key: KEY, room, secret: "not-the-secret" });
    expect(await wrong.next()).toEqual({ t: "error", code: "bad_room" });

    const back = new Client(`${url}/host`);
    await back.opened();
    back.send({ t: "open", v: 1, key: KEY, room, secret });
    expect(await back.next()).toEqual({ t: "opened", room, secret, conns: [conn] });
    expect(await p.next()).toEqual({ t: "relay", state: "host_online" });
    back.send({ t: "to", conn, msg: { t: "pong", n: 1 } });
    expect(await p.next()).toEqual({ t: "pong", n: 1 });
  });

  it("closes the room when the host doesn't come back in time", async () => {
    const { url } = await setup({ graceMs: 100 });
    const { host, room } = await openRoom(url);
    const p = new Client(`${url}/play/${room}`);
    await p.opened();
    await p.next();
    host.close();
    expect(await p.next()).toEqual({ t: "relay", state: "host_offline" });
    expect(await p.next()).toEqual({ t: "relay", state: "no_room" });
    expect((await p.closed).code).toBe(4404);
    expect(relay!.roomCount()).toBe(0);
  });

  it("lets the host remove a player and close the room", async () => {
    const { url } = await setup();
    const { host, room } = await openRoom(url);
    const p = new Client(`${url}/play/${room}`);
    await p.opened();
    const { conn } = await host.next();
    host.send({ t: "drop", conn });
    expect((await p.closed).code).toBe(4000);

    const q = new Client(`${url}/play/${room}`);
    await q.opened();
    await q.next();
    host.send({ t: "close" });
    expect(await q.until((m) => m.state === "no_room")).toEqual({ t: "relay", state: "no_room" });
    expect(relay!.roomCount()).toBe(0);
  });

  it("refuses a host frame that is too big for a player", async () => {
    const { url } = await setup();
    const { host, room } = await openRoom(url);
    const p = new Client(`${url}/play/${room}`);
    await p.opened();
    const { conn } = await host.next();
    host.send({ t: "to", conn, msg: { t: "notice", level: "info", text: "x".repeat(1024 * 1024 - 20) } });
    expect(await host.next()).toEqual({ t: "error", code: "too_big" });
  });
});
