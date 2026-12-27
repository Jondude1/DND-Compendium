/**
 * Table protocol, version 1.
 *
 * Two links are defined here:
 *  - the player link, between a browser and the host (directly, or through the relay);
 *  - the relay link, between the host and the relay, which carries many player links at once.
 *
 * The host is the DM's device. It owns the campaign and the rules, decides everything and sends each
 * player only what their hero can know. The website and the relay never decide anything about the game.
 *
 * Every frame is one JSON object with a `t` field. PROTOCOL.md describes the flow in plain words.
 */
import { z } from "zod";

export const PROTOCOL_VERSION = 1;

/** Largest frame a player may send, in bytes. */
export const MAX_PLAYER_FRAME = 16 * 1024;
/** Largest frame the host may send to one player, in bytes. A view with a big map fits easily. */
export const MAX_HOST_FRAME = 1024 * 1024;

const id = z.string().min(1).max(64).regex(/^[A-Za-z0-9_.:-]+$/, "ids use letters, digits and _ . : -");
const text = (max: number) => z.string().max(max);
const shortText = text(200);

/* ------------------------------------------------------------------ player -> host */

export const PlayerName = z
  .string()
  .trim()
  .min(1, "Pick a name")
  .max(32, "Names are 32 characters at most")
  .regex(/^[^\u0000-\u001f<>]+$/u, "Names can't have control characters or < >");

export const Pin = z.string().regex(/^\d{4,8}$/, "A PIN is 4 to 8 digits");

export const Hello = z
  .object({
    t: z.literal("hello"),
    v: z.literal(PROTOCOL_VERSION),
    name: PlayerName,
    /** The PIN this player picked the first time they joined. It lets them reclaim their seat. */
    pin: Pin.optional(),
    /** Token from an earlier `welcome`, so a reload doesn't need the PIN again. */
    resume: text(128).optional(),
    /** Build of the website, for the host's logs. */
    client: shortText.optional(),
  })
  .refine((h) => h.pin !== undefined || h.resume !== undefined, { message: "Send a PIN or a resume token" });

/** A map square as [x, y]. */
export const CellRef = z.tuple([z.number().int().min(0).max(199), z.number().int().min(0).max(199)]);

export const Answer = z.object({
  t: z.literal("answer"),
  promptId: id,
  /** One of the prompt's choice ids. */
  choice: id.optional(),
  /** The square picked, for a choice that lists `cells`. */
  cell: CellRef.optional(),
  /** Free text, only where the prompt allows it. */
  text: text(2000).optional(),
});

export const PlayerChat = z.object({
  t: z.literal("chat"),
  text: text(1000).min(1),
  /** Out of character: to the table, not to the story. */
  ooc: z.boolean().default(false),
});

export const Ping = z.object({ t: z.literal("ping"), n: z.number().int().nonnegative() });

export const PlayerMessage = z.discriminatedUnion("t", [Hello, Answer, PlayerChat, Ping]);
export type PlayerMessage = z.infer<typeof PlayerMessage>;

/* ------------------------------------------------------------------ host -> player */

/**
 * Map terrain uses the rules module's legend, one string per row:
 * `.` open, `,` difficult, `#` wall, `o` low cover, `H` high cover, and `?` for a square this hero
 * has not seen. Light uses `b` bright, `d` dim, `x` dark.
 */
export const MapView = z
  .object({
    name: shortText,
    width: z.number().int().min(1).max(200),
    height: z.number().int().min(1).max(200),
    terrain: z.array(z.string().regex(/^[.,#oH?]*$/)),
    light: z.array(z.string().regex(/^[bdx]*$/)).optional(),
    /** `v` for squares seen right now, `m` for squares only remembered. Unseen squares are `?` in terrain. */
    seen: z.array(z.string().regex(/^[vm]*$/)).optional(),
  })
  .superRefine((m, ctx) => {
    const rowsOk = (rows: string[]) => rows.length === m.height && rows.every((r) => r.length === m.width);
    if (!rowsOk(m.terrain)) ctx.addIssue({ code: "custom", message: "terrain must be height rows of width squares" });
    if (m.light && !rowsOk(m.light)) ctx.addIssue({ code: "custom", message: "light must match the terrain size" });
    if (m.seen && !rowsOk(m.seen)) ctx.addIssue({ code: "custom", message: "seen must match the terrain size" });
  });
export type MapView = z.infer<typeof MapView>;

export const TokenView = z.object({
  id,
  name: shortText,
  x: z.number().int().min(0),
  y: z.number().int().min(0),
  /** Squares per side: 1 for Medium, 2 for Large and so on. */
  size: z.number().int().min(1).max(4).default(1),
  side: z.enum(["party", "foe", "neutral"]),
  /** Set when this token is a player's hero. */
  seat: id.optional(),
  /** Exact HP, only when this player may know it. */
  hp: z.object({ now: z.number().int(), max: z.number().int().positive(), temp: z.number().int().min(0).default(0) }).optional(),
  /** A word the host picks when exact HP is hidden, such as "bloodied". */
  health: text(40).optional(),
  conditions: z.array(text(40)).max(20).default([]),
  concentrating: text(80).optional(),
});
export type TokenView = z.infer<typeof TokenView>;

export const LogLine = z.object({
  id,
  kind: z.enum(["narration", "action", "roll", "speech", "system"]),
  text: text(2000),
  /** The math behind a roll, such as "d20 14 + 5 = 19 vs AC 16 (advantage: hidden)". */
  math: text(500).optional(),
  /** Who spoke or acted, for display. */
  who: text(80).optional(),
});
export type LogLine = z.infer<typeof LogLine>;

export const View = z.object({
  t: z.literal("view"),
  /** Rises with every change, so an older view arriving late is ignored. */
  rev: z.number().int().nonnegative(),
  scene: z.object({ title: shortText, text: text(4000).optional() }),
  map: MapView.optional(),
  tokens: z.array(TokenView).max(200).default([]),
  turn: z
    .object({
      round: z.number().int().min(1),
      /** Token ids in initiative order, as far as this player knows it. */
      order: z.array(id).max(200),
      current: id,
    })
    .optional(),
  /** The newest lines, oldest first. The host sends up to 200. */
  log: z.array(LogLine).max(200).default([]),
});
export type View = z.infer<typeof View>;

const Ability = z.number().int().min(1).max(30);

export const Sheet = z.object({
  t: z.literal("sheet"),
  hero: z.object({
    name: shortText,
    species: shortText.optional(),
    className: shortText,
    subclass: shortText.optional(),
    level: z.number().int().min(1).max(20),
    xp: z.number().int().min(0).optional(),
    ac: z.number().int().min(0).max(40),
    speed: z.number().int().min(0).max(200),
    hp: z.object({ now: z.number().int(), max: z.number().int().positive(), temp: z.number().int().min(0).default(0) }),
    abilities: z.object({ str: Ability, dex: Ability, con: Ability, int: Ability, wis: Ability, cha: Ability }),
    proficiency: z.number().int().min(2).max(6),
    /** Spell slots by level, 1 to 9: [left, max]. */
    slots: z.array(z.tuple([z.number().int().min(0), z.number().int().min(0)])).max(9).default([]),
    features: z.array(z.object({ name: shortText, text: text(1000).optional(), uses: shortText.optional() })).max(60).default([]),
    items: z
      .array(
        z.object({
          name: shortText,
          qty: z.number().int().min(0).default(1),
          equipped: z.boolean().default(false),
          magic: z.boolean().default(false),
          attuned: z.boolean().default(false),
          text: text(1000).optional(),
        }),
      )
      .max(200)
      .default([]),
    spells: z.array(z.object({ name: shortText, level: z.number().int().min(0).max(9), prepared: z.boolean().default(true) })).max(200).default([]),
  }),
});
export type Sheet = z.infer<typeof Sheet>;

export const Choice = z.object({
  id,
  label: text(120),
  detail: text(500).optional(),
  /** Set when this choice needs a square, such as a move or an area spell: the squares allowed. */
  cells: z.array(CellRef).max(4000).optional(),
});

export const Prompt = z.object({
  t: z.literal("prompt"),
  id,
  title: text(120),
  text: text(2000).optional(),
  choices: z.array(Choice).max(60).default([]),
  /** Set when the player may type their own answer, such as "Try something". */
  freeText: z.object({ placeholder: text(120).default(""), maxLength: z.number().int().min(1).max(2000).default(500) }).optional(),
  /** When the host will choose for them, as an ISO time. The website shows a countdown. */
  deadline: z.string().datetime().optional(),
});
export type Prompt = z.infer<typeof Prompt>;

export const PromptDone = z.object({ t: z.literal("promptDone"), id, result: text(500).optional() });

export const Welcome = z.object({
  t: z.literal("welcome"),
  v: z.literal(PROTOCOL_VERSION),
  campaign: z.object({ name: shortText }),
  you: z.object({ playerId: id, name: PlayerName, seat: z.object({ id, hero: shortText }).optional() }),
  /** Keep this to rejoin without the PIN. */
  resume: text(128),
});

/** Who the player is now, after the DM seats or unseats them. */
export const Seated = z.object({
  t: z.literal("you"),
  you: z.object({ playerId: id, name: PlayerName, seat: z.object({ id, hero: shortText }).optional() }),
});

export const Denied = z.object({
  t: z.literal("denied"),
  reason: z.enum(["bad_pin", "name_taken", "kicked", "full", "closed", "version"]),
  text: text(300).optional(),
});

export const Waiting = z.object({ t: z.literal("waiting"), text: text(300) });

export const HostChat = z.object({
  t: z.literal("chat"),
  from: text(80),
  text: text(1000),
  ooc: z.boolean(),
  at: z.string().datetime(),
});

export const Notice = z.object({ t: z.literal("notice"), level: z.enum(["info", "warn"]), text: text(500) });
export const Pong = z.object({ t: z.literal("pong"), n: z.number().int().nonnegative() });
export const Bye = z.object({ t: z.literal("bye"), reason: text(300) });

/** Frames only the relay sends to a player. */
export const RelayState = z.object({
  t: z.literal("relay"),
  state: z.enum(["host_online", "host_offline", "no_room", "busy"]),
});

export const HostMessage = z.discriminatedUnion("t", [
  Welcome,
  Seated,
  Denied,
  Waiting,
  View,
  Sheet,
  Prompt,
  PromptDone,
  HostChat,
  Notice,
  Pong,
  Bye,
  RelayState,
]);
export type HostMessage = z.infer<typeof HostMessage>;

/* ------------------------------------------------------------------ relay link (host <-> relay) */

export const RoomCode = z.string().regex(/^[A-HJ-NP-Z2-9]{6}$/, "Room codes are 6 letters and digits");

export const RelayOpen = z.object({
  t: z.literal("open"),
  v: z.literal(PROTOCOL_VERSION),
  /** The relay's host key, set by whoever runs the relay. Keeps strangers from opening rooms. */
  key: text(256),
  /** To take back a room after a dropped connection, send its code and secret. */
  room: RoomCode.optional(),
  secret: text(128).optional(),
});

export const RelayTo = z.object({ t: z.literal("to"), conn: id, msg: z.unknown() });
export const RelayDrop = z.object({ t: z.literal("drop"), conn: id });
export const RelayClose = z.object({ t: z.literal("close") });

export const HostToRelay = z.discriminatedUnion("t", [RelayOpen, RelayTo, RelayDrop, RelayClose]);
export type HostToRelay = z.infer<typeof HostToRelay>;

export const RelayOpened = z.object({ t: z.literal("opened"), room: RoomCode, secret: text(128), conns: z.array(id) });
export const RelayConn = z.object({ t: z.literal("conn"), conn: id, open: z.boolean() });
export const RelayFrom = z.object({ t: z.literal("from"), conn: id, msg: z.unknown() });
export const RelayError = z.object({ t: z.literal("error"), code: z.enum(["bad_key", "bad_room", "bad_frame", "too_big", "version"]) });

export type RelayErrorCode = z.infer<typeof RelayError>["code"];

export const RelayToHost = z.discriminatedUnion("t", [RelayOpened, RelayConn, RelayFrom, RelayError]);
export type RelayToHost = z.infer<typeof RelayToHost>;

/** Parse a frame safely; returns undefined for anything malformed. */
export function parseFrame<T>(schema: z.ZodType<T>, raw: string): T | undefined {
  let json: unknown;
  try {
    json = JSON.parse(raw);
  } catch {
    return undefined;
  }
  const r = schema.safeParse(json);
  return r.success ? r.data : undefined;
}
