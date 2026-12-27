// @vitest-environment happy-dom
import { beforeEach, describe, expect, it } from "vitest";
import { App } from "../src/client/app.js";
import type { SocketLike } from "../src/client/connection.js";

class FakeSocket implements SocketLike {
  readyState = 0;
  sent: any[] = [];
  onopen: ((ev: unknown) => void) | null = null;
  onclose: ((ev: unknown) => void) | null = null;
  onmessage: ((ev: { data: unknown }) => void) | null = null;
  onerror: ((ev: unknown) => void) | null = null;
  constructor(readonly url: string) {}
  send(d: string) {
    this.sent.push(JSON.parse(d));
  }
  close() {
    this.readyState = 3;
    this.onclose?.({});
  }
  open() {
    this.readyState = 1;
    this.onopen?.({});
  }
  push(msg: unknown) {
    this.onmessage?.({ data: JSON.stringify(msg) });
  }
}

function memoryStorage() {
  const m = new Map<string, string>();
  return { getItem: (k: string) => m.get(k) ?? null, setItem: (k: string, v: string) => void m.set(k, v), removeItem: (k: string) => void m.delete(k), m };
}

const HASH = "#/join/ABC234?relay=wss%3A%2F%2Frelay.example";

let root: HTMLElement;
let sockets: FakeSocket[];
beforeEach(() => {
  document.body.innerHTML = '<div id="app"></div>';
  root = document.getElementById("app")!;
  sockets = [];
});

function start(storage = memoryStorage(), hash = HASH, pageProtocol = "https:") {
  const app = new App({
    root,
    hash,
    pageProtocol,
    storage,
    buildId: "t1",
    makeSocket: (url) => {
      const s = new FakeSocket(url);
      sockets.push(s);
      return s;
    },
  });
  app.start();
  return { app, storage };
}

function submitJoin(name: string, pin: string) {
  (root.querySelector('input[name="name"]') as HTMLInputElement).value = name;
  (root.querySelector('input[name="pin"]') as HTMLInputElement).value = pin;
  root.querySelector("form")!.dispatchEvent(new Event("submit", { cancelable: true }));
}

const welcome = { t: "welcome", v: 1, campaign: { name: "Tower" }, you: { playerId: "p1", name: "Jess", seat: { id: "seat-1", hero: "Aldric" } }, resume: "R".repeat(32) };
const view = {
  t: "view",
  rev: 1,
  scene: { title: "Tower" },
  map: { name: "Tower", width: 3, height: 2, terrain: ["..#", "o?H"] },
  tokens: [
    { id: "aldric", name: "Aldric", x: 0, y: 0, side: "party", seat: "seat-1", hp: { now: 10, max: 20 } },
    { id: "hob", name: "<img src=x onerror=alert(1)>", x: 1, y: 1, side: "foe", health: "bloodied" },
  ],
  turn: { round: 1, order: ["aldric", "hob"], current: "aldric" },
  log: [{ id: "l1", kind: "roll", text: "Aldric hits.", math: "d20 15 + 5 = 20 vs AC 18" }],
};

describe("website", () => {
  it("asks for an invite when there isn't one", () => {
    start(memoryStorage(), "");
    expect(root.textContent).toContain("Ask them for an invite link");
  });

  it("refuses a ws:// invite on a secure page", () => {
    start(memoryStorage(), "#/join/ABC234?relay=ws%3A%2F%2Frelay.example");
    expect(root.textContent).toContain("without encryption");
    expect(sockets).toHaveLength(0);
  });

  it("checks the name and PIN before connecting", () => {
    start();
    submitJoin("Jess", "12");
    expect(root.querySelector(".error")!.textContent).toMatch(/4 to 8 digits/);
    expect(sockets).toHaveLength(0);
  });

  it("joins, says hello, remembers the resume token but never the PIN", () => {
    const { storage } = start();
    submitJoin("Jess", "4321");
    expect(sockets[0]!.url).toBe("wss://relay.example/play/ABC234");
    sockets[0]!.open();
    expect(sockets[0]!.sent[0]).toMatchObject({ t: "hello", v: 1, name: "Jess", pin: "4321", client: "web/t1" });
    sockets[0]!.push({ t: "relay", state: "host_online" });
    sockets[0]!.push(welcome);
    const saved = storage.m.get("dndc:table:ABC234")!;
    expect(JSON.parse(saved)).toEqual({ name: "Jess", resume: welcome.resume });
    expect(saved).not.toContain("4321");
    expect(root.querySelector(".status")!.textContent).toBe("Playing Aldric as Jess");
  });

  it("rejoins with the saved token without asking for the PIN", () => {
    const storage = memoryStorage();
    storage.setItem("dndc:table:ABC234", JSON.stringify({ name: "Jess", resume: "R".repeat(32) }));
    start(storage);
    sockets[0]!.open();
    expect(sockets[0]!.sent[0]).toEqual({ t: "hello", v: 1, name: "Jess", resume: "R".repeat(32), client: "web/t1" });
  });

  it("draws the map, tokens, initiative and log, with names as plain text", () => {
    start();
    submitJoin("Jess", "4321");
    sockets[0]!.open();
    sockets[0]!.push(welcome);
    sockets[0]!.push(view);
    expect(root.querySelectorAll("rect.cell")).toHaveLength(6);
    expect(root.querySelector('.token[data-id="aldric"]')!.classList.contains("mine")).toBe(true);
    expect(root.querySelector('.token[data-id="aldric"]')!.classList.contains("current")).toBe(true);
    expect(root.querySelector(".initiative .current")!.textContent).toBe("Aldric");
    expect(root.querySelector(".log .math")!.textContent).toBe("d20 15 + 5 = 20 vs AC 18");
    expect(root.querySelector("img")).toBeNull();
    expect(root.querySelector('.token[data-id="hob"] title')!.textContent).toContain("<img");
  });

  it("ignores frames that break the protocol", () => {
    start();
    submitJoin("Jess", "4321");
    sockets[0]!.open();
    sockets[0]!.push(welcome);
    sockets[0]!.push({ ...view, map: { ...view.map, terrain: ["bad"] } });
    expect(root.querySelectorAll("rect.cell")).toHaveLength(0);
  });

  it("shows a prompt and sends the chosen answer", () => {
    start();
    submitJoin("Jess", "4321");
    sockets[0]!.open();
    sockets[0]!.push(welcome);
    sockets[0]!.push({ t: "prompt", id: "q1", title: "Aldric's turn", choices: [{ id: "attack", label: "Attack" }], freeText: { placeholder: "Try something" } });
    const button = root.querySelector('[data-choice="attack"]') as HTMLButtonElement;
    expect(button.textContent).toContain("Attack");
    button.click();
    expect(sockets[0]!.sent.at(-1)).toEqual({ t: "answer", promptId: "q1", choice: "attack" });
    expect(root.querySelector(".prompt")).toBeNull();
  });

  it("sends free text when the prompt allows it", () => {
    start();
    submitJoin("Jess", "4321");
    sockets[0]!.open();
    sockets[0]!.push(welcome);
    sockets[0]!.push({ t: "prompt", id: "q2", title: "Turn", choices: [], freeText: { placeholder: "Try something" } });
    const input = root.querySelector(".free input") as HTMLInputElement;
    input.value = "Kick the table over";
    root.querySelector(".free")!.dispatchEvent(new Event("submit", { cancelable: true }));
    expect(sockets[0]!.sent.at(-1)).toEqual({ t: "answer", promptId: "q2", text: "Kick the table over" });
  });

  it("goes back to the join form with a message after a wrong PIN", () => {
    start();
    submitJoin("Jess", "4321");
    sockets[0]!.open();
    sockets[0]!.push({ t: "denied", reason: "bad_pin" });
    expect(root.querySelector(".error")!.textContent).toBe("That PIN doesn't match this name.");
    expect((root.querySelector('input[name="name"]') as HTMLInputElement).value).toBe("Jess");
  });

  it("says hello again when the host comes back", () => {
    start();
    submitJoin("Jess", "4321");
    sockets[0]!.open();
    sockets[0]!.push(welcome);
    sockets[0]!.push({ t: "relay", state: "host_offline" });
    expect(root.querySelector(".status")!.textContent).toContain("offline");
    sockets[0]!.push({ t: "relay", state: "host_online" });
    expect(sockets[0]!.sent.filter((m) => m.t === "hello")).toHaveLength(2);
    expect(sockets[0]!.sent.at(-1).resume).toBe(welcome.resume);
  });

  it("shows the hero sheet with magic items", () => {
    start();
    submitJoin("Jess", "4321");
    sockets[0]!.open();
    sockets[0]!.push(welcome);
    sockets[0]!.push({
      t: "sheet",
      hero: { name: "Aldric", className: "Fighter", level: 3, ac: 18, speed: 30, hp: { now: 20, max: 28 }, abilities: { str: 16, dex: 12, con: 14, int: 10, wis: 12, cha: 8 }, proficiency: 2, items: [{ name: "Cloak of Protection", magic: true, attuned: true, equipped: true }] },
    });
    (root.querySelector('[data-tab="sheet"]') as HTMLButtonElement).click();
    expect(root.querySelector(".sheet")!.textContent).toContain("HP 20/28");
    expect(root.querySelector(".items .magic")!.textContent).toContain("Cloak of Protection");
  });
});

describe("update check", () => {
  it("reports a newer build only", async () => {
    const { checkOnce } = await import("../src/client/update.js");
    const found: string[] = [];
    const fetchImpl = (async () => ({ ok: true, json: async () => ({ version: "t2" }) })) as unknown as typeof fetch;
    expect(await checkOnce({ buildId: "t1", url: "/version.json", onNewVersion: (v) => found.push(v), fetchImpl })).toBe(true);
    const same = (async () => ({ ok: true, json: async () => ({ version: "t1" }) })) as unknown as typeof fetch;
    expect(await checkOnce({ buildId: "t1", url: "/version.json", onNewVersion: (v) => found.push(v), fetchImpl: same })).toBe(false);
    expect(found).toEqual(["t2"]);
  });
});

describe("picking a square", () => {
  it("highlights the allowed squares and sends the one tapped", () => {
    start();
    submitJoin("Jess", "4321");
    sockets[0]!.open();
    sockets[0]!.push(welcome);
    sockets[0]!.push(view);
    sockets[0]!.push({ t: "prompt", id: "q3", title: "Turn", choices: [{ id: "move", label: "Move", cells: [[1, 0], [0, 1]] }] });
    (root.querySelector('[data-choice="move"]') as HTMLButtonElement).click();
    expect(root.querySelector(".pick-bar")!.textContent).toContain("Move");
    const squares = root.querySelectorAll(".pickable");
    expect(squares).toHaveLength(2);
    (root.querySelector('[data-cell="0,1"]') as SVGElement).dispatchEvent(new Event("click"));
    expect(sockets[0]!.sent.at(-1)).toEqual({ t: "answer", promptId: "q3", choice: "move", cell: [0, 1] });
    expect(root.querySelector(".pickable")).toBeNull();
  });

  it("can be cancelled without answering", () => {
    start();
    submitJoin("Jess", "4321");
    sockets[0]!.open();
    sockets[0]!.push(welcome);
    sockets[0]!.push(view);
    sockets[0]!.push({ t: "prompt", id: "q4", title: "Turn", choices: [{ id: "move", label: "Move", cells: [[1, 0]] }] });
    (root.querySelector('[data-choice="move"]') as HTMLButtonElement).click();
    (root.querySelector(".pick-bar button") as HTMLButtonElement).click();
    expect(root.querySelector(".pickable")).toBeNull();
    expect(sockets[0]!.sent.filter((m) => m.t === "answer")).toHaveLength(0);
  });
});

describe("map tools", () => {
  function table() {
    const r = start();
    submitJoin("Jess", "4321");
    sockets[0]!.open();
    sockets[0]!.push(welcome);
    return r;
  }

  it("zooms in and out and shows the whole map again", () => {
    table();
    sockets[0]!.push(view);
    const box = () => root.querySelector("svg.map")!.getAttribute("viewBox");
    expect(box()).toBe("0 0 96 64");
    (root.querySelector('[aria-label="Zoom in"]') as HTMLButtonElement).click();
    expect(box()).not.toBe("0 0 96 64");
    (root.querySelector('[aria-label="Show the whole map"]') as HTMLButtonElement).click();
    expect(box()).toBe("0 0 96 64");
  });

  it("keeps the zoom when a new view arrives", () => {
    table();
    sockets[0]!.push(view);
    (root.querySelector('[aria-label="Zoom in"]') as HTMLButtonElement).click();
    const zoomed = root.querySelector("svg.map")!.getAttribute("viewBox");
    sockets[0]!.push({ ...view, rev: 2 });
    expect(root.querySelector("svg.map")!.getAttribute("viewBox")).toBe(zoomed);
  });

  it("dims remembered squares and can hide them", () => {
    const { storage } = table();
    sockets[0]!.push({ ...view, map: { ...view.map, seen: ["vvv", "mvv"] } });
    expect(root.querySelectorAll(".remembered")).toHaveLength(1);
    (root.querySelector('[data-tab="settings"]') as HTMLButtonElement).click();
    const box = root.querySelector('input[name="memory"]') as HTMLInputElement;
    box.checked = false;
    box.dispatchEvent(new Event("change"));
    expect(root.querySelectorAll(".remembered")).toHaveLength(0);
    expect(JSON.parse(storage.m.get("dndc:display")!).memory).toBe(false);
  });

  it("turns the grid and names on and off from settings", () => {
    table();
    sockets[0]!.push(view);
    expect(root.querySelector(".grid")).not.toBeNull();
    (root.querySelector('[data-tab="settings"]') as HTMLButtonElement).click();
    const grid = root.querySelector('input[name="grid"]') as HTMLInputElement;
    grid.checked = false;
    grid.dispatchEvent(new Event("change"));
    expect(root.querySelector(".grid")).toBeNull();
    const names = root.querySelector('input[name="names"]') as HTMLInputElement;
    names.checked = true;
    names.dispatchEvent(new Event("change"));
    expect(root.querySelector(".token-name")!.textContent).toBe("Aldric");
  });

  it("switches the measuring tool on and off", () => {
    table();
    sockets[0]!.push(view);
    const measure = root.querySelector('[data-tool="measure"]') as HTMLButtonElement;
    measure.click();
    expect(measure.getAttribute("aria-pressed")).toBe("true");
    expect(root.querySelector("svg.map")!.classList.contains("measuring")).toBe(true);
    measure.click();
    expect(root.querySelector("svg.map")!.classList.contains("measuring")).toBe(false);
  });

  it("draws a ruler with the distance in feet", async () => {
    const { drawRuler } = await import("../src/client/ui/map.js");
    const layer = document.createElementNS("http://www.w3.org/2000/svg", "g");
    drawRuler(layer, [0, 0], [4, 2]);
    expect(layer.querySelector(".ruler-text")!.textContent).toBe("20 ft");
  });
});
