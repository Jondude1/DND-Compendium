import { describe, expect, it } from "vitest";
import { HostMessage, HostToRelay, PlayerMessage, parseFrame } from "../src/shared/protocol.js";

const hello = { t: "hello", v: 1, name: "Jess", pin: "1234" };

describe("player frames", () => {
  it("accepts a hello with a PIN or a resume token", () => {
    expect(PlayerMessage.safeParse(hello).success).toBe(true);
    expect(PlayerMessage.safeParse({ t: "hello", v: 1, name: "Jess", resume: "abc" }).success).toBe(true);
  });

  it("rejects a hello with neither PIN nor resume token", () => {
    expect(PlayerMessage.safeParse({ t: "hello", v: 1, name: "Jess" }).success).toBe(false);
  });

  it("rejects bad PINs, empty names and names with markup", () => {
    expect(PlayerMessage.safeParse({ ...hello, pin: "12" }).success).toBe(false);
    expect(PlayerMessage.safeParse({ ...hello, pin: "12a4" }).success).toBe(false);
    expect(PlayerMessage.safeParse({ ...hello, name: "   " }).success).toBe(false);
    expect(PlayerMessage.safeParse({ ...hello, name: "<img src=x>" }).success).toBe(false);
    expect(PlayerMessage.safeParse({ ...hello, name: "x".repeat(33) }).success).toBe(false);
  });

  it("rejects another protocol version and unknown types", () => {
    expect(PlayerMessage.safeParse({ ...hello, v: 2 }).success).toBe(false);
    expect(PlayerMessage.safeParse({ t: "overrule", hp: 99 }).success).toBe(false);
  });

  it("keeps chat and answers within their limits", () => {
    expect(PlayerMessage.safeParse({ t: "chat", text: "hi" }).success).toBe(true);
    expect(PlayerMessage.safeParse({ t: "chat", text: "" }).success).toBe(false);
    expect(PlayerMessage.safeParse({ t: "chat", text: "a".repeat(1001) }).success).toBe(false);
    expect(PlayerMessage.safeParse({ t: "answer", promptId: "q1", choice: "attack" }).success).toBe(true);
    expect(PlayerMessage.safeParse({ t: "answer", promptId: "q 1", choice: "attack" }).success).toBe(false);
  });

  it("parseFrame returns undefined for junk", () => {
    expect(parseFrame(PlayerMessage, "not json")).toBeUndefined();
    expect(parseFrame(PlayerMessage, "[]")).toBeUndefined();
    expect(parseFrame(PlayerMessage, JSON.stringify(hello))).toEqual(hello);
  });
});

describe("host frames", () => {
  const view = {
    t: "view",
    rev: 3,
    scene: { title: "Tower" },
    map: { name: "Tower", width: 3, height: 2, terrain: ["..#", "o?H"], light: ["bbd", "xdb"] },
    tokens: [{ id: "a", name: "Aldric", x: 0, y: 0, side: "party" }],
    log: [{ id: "l1", kind: "roll", text: "Hit", math: "d20 14 + 5 = 19" }],
  };

  it("accepts a view and fills defaults", () => {
    const r = HostMessage.safeParse(view);
    expect(r.success).toBe(true);
    if (r.success && r.data.t === "view") expect(r.data.tokens[0]!.size).toBe(1);
  });

  it("rejects a map whose rows don't match its size or legend", () => {
    expect(HostMessage.safeParse({ ...view, map: { ...view.map, terrain: ["..", "o?H"] } }).success).toBe(false);
    expect(HostMessage.safeParse({ ...view, map: { ...view.map, terrain: ["..X", "o?H"] } }).success).toBe(false);
    expect(HostMessage.safeParse({ ...view, map: { ...view.map, light: ["bbd"] } }).success).toBe(false);
  });

  it("accepts a full hero sheet", () => {
    const sheet = {
      t: "sheet",
      hero: {
        name: "Selka",
        className: "Wizard",
        subclass: "Evoker",
        level: 3,
        ac: 12,
        speed: 30,
        hp: { now: 14, max: 17 },
        abilities: { str: 8, dex: 14, con: 14, int: 17, wis: 12, cha: 10 },
        proficiency: 2,
        slots: [[3, 4], [1, 2]],
        items: [{ name: "Wand of Magic Missiles", magic: true, attuned: false }],
      },
    };
    expect(HostMessage.safeParse(sheet).success).toBe(true);
    expect(HostMessage.safeParse({ ...sheet, hero: { ...sheet.hero, level: 21 } }).success).toBe(false);
  });

  it("accepts the relay link frames", () => {
    expect(HostToRelay.safeParse({ t: "open", v: 1, key: "k" }).success).toBe(true);
    expect(HostToRelay.safeParse({ t: "open", v: 1, key: "k", room: "ABC234", secret: "s" }).success).toBe(true);
    expect(HostToRelay.safeParse({ t: "open", v: 1, key: "k", room: "abc" }).success).toBe(false);
    expect(HostToRelay.safeParse({ t: "to", conn: "c1", msg: { t: "pong", n: 1 } }).success).toBe(true);
  });
});
