import { afterEach, describe, expect, it } from "vitest";
import type { Relay } from "../src/server/relay.js";
import { DemoHost } from "../src/sim/host.js";
import { Client, KEY, startRelay } from "./helpers.js";

let relay: Relay | undefined;
let host: DemoHost | undefined;
afterEach(async () => {
  host?.stop();
  await relay?.close();
  relay = undefined;
  host = undefined;
});

async function table() {
  const r = await startRelay();
  relay = r.relay;
  host = new DemoHost({ relayUrl: r.url, hostKey: KEY, roll: () => 15 });
  const room = await host.start();
  return { url: r.url, room };
}

async function join(url: string, room: string, hello: object) {
  const p = new Client(`${url}/play/${room}`);
  await p.opened();
  await p.next(); // relay state
  p.send({ t: "hello", v: 1, ...hello });
  return p;
}

describe("demo host through the relay", () => {
  it("welcomes a new player, seats them and sends their sheet, view and turn", async () => {
    const { url, room } = await table();
    const p = await join(url, room, { name: "Jess", pin: "4321" });
    const welcome = await p.next();
    expect(welcome).toMatchObject({ t: "welcome", v: 1, you: { name: "Jess", seat: { id: "seat-1", hero: "Aldric" } } });
    expect(typeof welcome.resume).toBe("string");
    expect(await p.next()).toMatchObject({ t: "sheet", hero: { name: "Aldric", className: "Fighter" } });
    const view = await p.until((m) => m.t === "view");
    expect(view.map.terrain).toHaveLength(8);
    const prompt = await p.until((m) => m.t === "prompt");
    expect(prompt.title).toBe("Aldric's turn");
  });

  it("hides foes' exact HP from players", async () => {
    const { url, room } = await table();
    const p = await join(url, room, { name: "Jess", pin: "4321" });
    const view = await p.until((m) => m.t === "view");
    for (const t of view.tokens.filter((x: any) => x.side === "foe")) {
      expect(t.hp).toBeUndefined();
      expect(t.health).toBe("unhurt");
    }
    expect(view.tokens.find((x: any) => x.id === "aldric").hp).toEqual({ now: 24, max: 24, temp: 0 });
  });

  it("acts on an answer, logs the roll with its math and closes the prompt", async () => {
    const { url, room } = await table();
    const p = await join(url, room, { name: "Jess", pin: "4321" });
    const prompt = await p.until((m) => m.t === "prompt");
    p.send({ t: "answer", promptId: prompt.id, choice: "attack" });
    expect(await p.until((m) => m.t === "promptDone")).toEqual({ t: "promptDone", id: prompt.id });
    const view = await p.until((m) => m.t === "view" && m.log.some((l: any) => l.kind === "roll"));
    const roll = view.log.find((l: any) => l.kind === "roll");
    expect(roll.math).toBe("d20 15 + 5 = 20 vs AC 18");
  });

  it("ignores answers to someone else's prompt or a stale one", async () => {
    const { url, room } = await table();
    const a = await join(url, room, { name: "Jess", pin: "4321" });
    const prompt = await a.until((m) => m.t === "prompt");
    const b = await join(url, room, { name: "Sam", pin: "1111" });
    await b.until((m) => m.t === "view");
    while (!(await a.quiet(150))); // views from Sam joining
    b.send({ t: "answer", promptId: prompt.id, choice: "attack" });
    a.send({ t: "answer", promptId: "q-made-up", choice: "attack" });
    expect(await a.quiet(300)).toBe(true);
  });

  it("lets a player rejoin with the resume token, and refuses a wrong PIN", async () => {
    const { url, room } = await table();
    const first = await join(url, room, { name: "Jess", pin: "4321" });
    const { resume } = await first.next();
    first.close();

    const again = await join(url, room, { name: "jess", resume });
    expect(await again.next()).toMatchObject({ t: "welcome", you: { name: "Jess", seat: { id: "seat-1" } } });

    const thief = await join(url, room, { name: "Jess", pin: "0000" });
    expect(await thief.next()).toMatchObject({ t: "denied", reason: "bad_pin" });
    const forged = await join(url, room, { name: "Jess", resume: "x".repeat(32) });
    expect(await forged.next()).toMatchObject({ t: "denied", reason: "bad_pin" });
  });

  it("locks a name after five wrong PINs", async () => {
    const { url, room } = await table();
    const first = await join(url, room, { name: "Jess", pin: "4321" });
    await first.next();
    for (let i = 0; i < 5; i++) {
      const bad = await join(url, room, { name: "Jess", pin: `000${i}` });
      expect(await bad.next()).toMatchObject({ t: "denied", reason: "bad_pin" });
    }
    const right = await join(url, room, { name: "Jess", pin: "4321" });
    expect(await right.next()).toMatchObject({ t: "denied", text: expect.stringMatching(/10 minutes/) });
  });

  it("moves a player's old connection off when they sign in somewhere else", async () => {
    const { url, room } = await table();
    const phone = await join(url, room, { name: "Jess", pin: "4321" });
    await phone.next();
    const laptop = await join(url, room, { name: "Jess", pin: "4321" });
    expect(await laptop.next()).toMatchObject({ t: "welcome" });
    expect((await phone.closed).code).toBe(4000);
  });

  it("shares chat with everyone at the table", async () => {
    const { url, room } = await table();
    const a = await join(url, room, { name: "Jess", pin: "4321" });
    await a.next();
    const b = await join(url, room, { name: "Sam", pin: "1111" });
    await b.next();
    b.send({ t: "chat", text: "Hi all", ooc: true });
    expect(await a.until((m) => m.t === "chat")).toMatchObject({ from: "Sam", text: "Hi all", ooc: true });
  });
});

describe("demo host moves", () => {
  it("offers squares for a move and takes only one of them", async () => {
    const { url, room } = await table();
    const p = await join(url, room, { name: "Jess", pin: "4321" });
    const prompt = await p.until((m) => m.t === "prompt");
    const move = prompt.choices.find((c: any) => c.id === "move");
    expect(move.cells.length).toBeGreaterThan(0);
    const [x, y] = move.cells[0];
    p.send({ t: "answer", promptId: prompt.id, choice: "move", cell: [x, y] });
    const view = await p.until((m) => m.t === "view" && m.tokens.find((t: any) => t.id === "aldric").x === x);
    expect(view.tokens.find((t: any) => t.id === "aldric").y).toBe(y);
  });
});
