import { describe, expect, it } from "vitest";
import { TokenBucket } from "../src/server/rate.js";
import { isMixedContent, parseInvite } from "../src/client/invite.js";
import { initialState, reduce } from "../src/client/store.js";
import { Camera, fit, pan, zoom, MAX_SCALE } from "../src/client/ui/camera.js";
import { feetBetween } from "../src/client/ui/ruler.js";
import { DEFAULT_SETTINGS, loadSettings, saveSettings } from "../src/client/ui/settings.js";

describe("TokenBucket", () => {
  it("allows a burst, then refills over time", () => {
    let now = 0;
    const b = new TokenBucket(3, 1, () => now);
    expect([b.take(), b.take(), b.take(), b.take()]).toEqual([true, true, true, false]);
    now = 1000;
    expect(b.take()).toBe(true);
    expect(b.take()).toBe(false);
    now = 100_000;
    expect([b.take(), b.take(), b.take(), b.take()]).toEqual([true, true, true, false]);
  });
});

describe("invites", () => {
  it("reads a relay invite", () => {
    expect(parseInvite("#/join/ABC234?relay=wss%3A%2F%2Frelay.example%2Fbase")).toEqual({
      room: "ABC234",
      endpoint: "wss://relay.example/base/play/ABC234",
    });
  });

  it("reads a direct host invite", () => {
    expect(parseInvite("#/join/abc234?host=wss://table.example/play")).toEqual({ room: "ABC234", endpoint: "wss://table.example/play" });
  });

  it("rejects bad rooms, non-WebSocket addresses and addresses with logins", () => {
    expect(parseInvite("#/join/AB?relay=wss://x")).toBeUndefined();
    expect(parseInvite("#/join/ABC234?relay=https://x")).toBeUndefined();
    expect(parseInvite("#/join/ABC234?relay=javascript:alert(1)")).toBeUndefined();
    expect(parseInvite("#/join/ABC234?relay=wss://u:p@x")).toBeUndefined();
    expect(parseInvite("#/join/ABC234")).toBeUndefined();
    expect(parseInvite("")).toBeUndefined();
  });

  it("spots ws:// from an https page", () => {
    expect(isMixedContent("ws://x/play/ABC234", "https:")).toBe(true);
    expect(isMixedContent("wss://x/play/ABC234", "https:")).toBe(false);
    expect(isMixedContent("ws://localhost:8080/play/ABC234", "http:")).toBe(false);
  });
});

describe("store", () => {
  const view = (rev: number) => ({ t: "view" as const, rev, scene: { title: `r${rev}` }, tokens: [], log: [] });

  it("ignores a view older than the one shown", () => {
    let s = reduce(initialState, { type: "message", msg: view(5) });
    s = reduce(s, { type: "message", msg: view(4) });
    expect(s.view?.rev).toBe(5);
    s = reduce(s, { type: "message", msg: view(6) });
    expect(s.view?.rev).toBe(6);
  });

  it("adds, replaces and removes prompts", () => {
    const p = { t: "prompt" as const, id: "q1", title: "Your turn", choices: [] };
    let s = reduce(initialState, { type: "message", msg: p });
    s = reduce(s, { type: "message", msg: { ...p, title: "Still your turn" } });
    expect(s.prompts.map((x) => x.title)).toEqual(["Still your turn"]);
    s = reduce(s, { type: "answered", promptId: "q1" });
    expect(s.prompts).toEqual([]);
  });

  it("drops open prompts when the host goes offline or the link closes", () => {
    const p = { t: "prompt" as const, id: "q1", title: "Your turn", choices: [] };
    const withPrompt = reduce(initialState, { type: "message", msg: p });
    expect(reduce(withPrompt, { type: "message", msg: { t: "relay", state: "host_offline" } }).prompts).toEqual([]);
    expect(reduce(withPrompt, { type: "link", link: "closed" }).prompts).toEqual([]);
  });

  it("updates the seat when the DM seats the player", () => {
    let s = reduce(initialState, { type: "message", msg: { t: "waiting", text: "Soon" } });
    s = reduce(s, { type: "message", msg: { t: "you", you: { playerId: "p1", name: "Jess", seat: { id: "seat-1", hero: "Tamsin" } } } });
    expect(s.you?.seat?.hero).toBe("Tamsin");
    expect(s.waiting).toBeUndefined();
  });

  it("keeps the newest 200 chat lines", () => {
    let s = initialState;
    for (let i = 0; i < 250; i++) s = reduce(s, { type: "message", msg: { t: "chat", from: "a", text: `${i}`, ooc: true, at: new Date(0).toISOString() } });
    expect(s.chat).toHaveLength(200);
    expect(s.chat[0]!.text).toBe("50");
  });
});


describe("camera", () => {
  const full = fit(320, 160);
  it("zooms around the pointer and keeps that point still", () => {
    const b = zoom(full, 2, 80, 40, full);
    expect(b.w).toBe(160);
    expect(b.h).toBe(80);
    // The point at 80,40 stays at the same place in the view.
    expect((80 - b.x) / b.w).toBeCloseTo((80 - full.x) / full.w);
  });
  it("stops at the zoom limits", () => {
    let b = full;
    for (let i = 0; i < 20; i++) b = zoom(b, 2, 0, 0, full);
    expect(full.w / b.w).toBe(MAX_SCALE);
  });
  it("doesn't pan the map off screen", () => {
    const b = pan(full, -10_000, 0, full);
    expect(b.x).toBeLessThanOrEqual(full.w);
  });
  it("keeps its view across redraws of the same map, and resets for a new map", () => {
    const c = new Camera();
    c.frame(320, 160);
    c.zoomBy(2);
    expect(c.frame(320, 160).w).toBe(160);
    expect(c.frame(640, 160).w).toBe(640);
  });
});

describe("ruler", () => {
  it("counts every square as 5 ft, diagonals too", () => {
    expect(feetBetween([0, 0], [3, 0])).toBe(15);
    expect(feetBetween([0, 0], [3, 3])).toBe(15);
    expect(feetBetween([2, 5], [0, 0])).toBe(25);
  });
});

describe("display settings", () => {
  it("load defaults, keep what's saved and ignore junk", () => {
    const m = new Map<string, string>();
    const store = { getItem: (k: string) => m.get(k) ?? null, setItem: (k: string, v: string) => void m.set(k, v) };
    expect(loadSettings(store)).toEqual(DEFAULT_SETTINGS);
    expect(loadSettings(store, true).reduceMotion).toBe(true);
    saveSettings(store, { ...DEFAULT_SETTINGS, grid: false });
    expect(loadSettings(store).grid).toBe(false);
    m.set("dndc:display", '{"grid":"yes","names":true}');
    expect(loadSettings(store)).toEqual({ ...DEFAULT_SETTINGS, names: true });
    m.set("dndc:display", "not json");
    expect(loadSettings(store)).toEqual(DEFAULT_SETTINGS);
  });
});
