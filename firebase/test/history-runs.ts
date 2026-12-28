import { initializeTestEnvironment } from "@firebase/rules-unit-testing";
import fc from "fast-check";
import firebase from "firebase/compat/app";
import { sdk, send, symbols } from "./fuzz";
import * as h from "./harness";
import * as m from "./model";

// The history runs (M3-10, PLAN 3.1, the History rows): a run is some steps on one list with a history, from a
// share and an entry to the delete of the list and one made again under its id. The model and the rules agree on
// every request, and no step breaks what the history promises (breach), which is worked out from the documents and
// not from the model's rows. fuzz.ts covers each row's boundary in one request; this is what follows from many.
const [BOB, CAROL, DAN, ALICE] = ["bob", "carol", "dan", "alice"]; // the creator, two members, a stranger
const H1 = "Kq3ZtW9xLm2RbV7nPc4D";
export const LIST = "lists/Pz8YwV2nQs5TxK1mRc7B";
const ITEMS = [h.itemId("i1"), h.itemId("i2")];
export const LOGS = ["g1", "g2", "g3", "g4"].map((g) => `${LIST}/history/${h.itemId(g)}`);
// The last share, and the entries from before it, one in bob's log and one in a closed log: only bob reads them.
const SHARED = new Date(1);
const OLDER = LOGS.slice(0, 2).map((log) => `${log}/changes/${h.itemId("older")}`);
const LISTED: m.Doc = {
    ...{ kind: "PLAIN", name: "Food", createdBy: BOB, sharedWith: H1, schemaVersion: 1 },
    ...{ createdAt: m.T0, updatedAt: m.T0, itemCount: 0, haveCount: 0 },
};
const MEMBER = { role: "member", displayName: "Name", joinedAt: m.T0 };
const START: m.World = new Map<string, m.Doc>([
    [
        m.household(H1),
        { name: "Home", createdBy: BOB, createdAt: m.T0, ownerUid: BOB, deleted: false },
    ],
    [m.member(H1, BOB), { ...MEMBER, role: "owner" }],
    [m.member(H1, CAROL), MEMBER],
    [m.member(H1, DAN), MEMBER],
    [LIST, { ...LISTED, historyFrom: SHARED, historyPrivate: true }],
    ...[BOB, null, CAROL].map((uid, i): [string, m.Doc] => [
        LOGS[i] ?? "",
        { uid, since: uid === CAROL ? SHARED : m.T0, ...(uid ? {} : { until: SHARED }) },
    ]),
    ...OLDER.map((path): [string, m.Doc] => [path, { item: ITEMS[0] ?? "", at: m.T0 }]),
]);

// A step: what (one of `kinds`), by whom, on which item and log (from 2 on their own, if there is one), the name of
// a tick's entry, what its entry says of an entry before it, and a number for the rest.
const step = fc.record({
    op: fc.nat(999),
    by: fc.constantFrom(BOB, BOB, CAROL, CAROL, DAN, ALICE),
    iid: fc.constantFrom(...ITEMS),
    log: fc.nat(7),
    name: fc.constantFrom("Milk", "Milk", "Oat milk", ""),
    back: fc.constantFrom("", "undoes", "redoes", "redoes"),
    v: fc.nat(999),
});
type Step = typeof step extends fc.Arbitrary<infer T> ? T : never;
export const runs = fc.array(step, { minLength: 1, maxLength: 50, size: "max" });

// What a step may do, by the list as it is, so that a run gets to its end: each as often as it is named.
const OPEN =
    "entry entry entry entry entry entry make make close close reopen member member share share share read read read";
const KINDS = {
    open: `${OPEN} flag erase drop start`,
    plain: "start start share member entry make read",
    deleting:
        "erase erase drop drop clear clear clear clear remove remove remove share close member entry make read read",
    gone: "again again again read entry erase close",
};
const kinds = (list: m.Doc | undefined): string[] =>
    KINDS[
        !list ? "gone" : list.deleting ? "deleting" : "historyFrom" in list ? "open" : "plain"
    ].split(" ");

const under = (world: m.World, path: string): string[] =>
    [...world.keys()].filter((p) => p.startsWith(`${path}/`));
const logOf = (entry: string): string => entry.split("/").slice(0, 4).join("/");

// The change of an item with its entry in `log`, as the app writes them: a tick, a rename or a removal of one that
// is there, else an add, or the entry alone of one removed before. The entry's id is new.
function change(world: m.World, s: Step, log: string, cid: string): m.Write[] {
    const path = `${LIST}/items/${s.iid}`;
    const [list, item] = [world.get(LIST) ?? {}, world.get(path)];
    const by: m.Doc = { updatedAt: m.NOW, updatedBy: s.by };
    const count = (items: number, haves: number): m.Write => ({
        op: "update",
        path: LIST,
        data: {
            itemCount: Number(list.itemCount) + items,
            haveCount: Number(list.haveCount) + haves,
            ...{ countedItem: s.iid, updatedAt: m.NOW },
        },
    });
    // A Redo names an Undo or Redo (H2); where there is none it is an Undo, but now and then names any entry, which
    // the rules refuse of a plain change.
    const all = under(world, log);
    const undone = all.filter((e) => "step" in (world.get(e) ?? {}));
    const guided = s.back === "redoes" && s.v % 4 > 0;
    const named = guided && undone.length > 0 ? undone : all;
    const key = guided && undone.length === 0 ? "undoes" : s.back;
    const to = named[s.v % (named.length || 1)]?.split("/").at(-1);
    const back: m.Doc = key && to !== undefined ? { [key]: to, step: "other" } : {};
    const entry = (data: m.Doc): m.Write => ({
        op: "set",
        path: `${log}/changes/${cid}`,
        data: { item: s.iid, at: m.NOW, base: null, ...data, ...back },
    });
    const whole = (d: m.Doc): m.Fields =>
        new m.Fields({ name: d.name ?? "", have: d.have ?? false, createdAt: d.createdAt ?? m.T0 });
    if (!item) {
        const added: m.Doc = { name: "Milk", have: false, createdAt: m.NOW };
        if (s.v % 3 === 0) return [entry({ before: whole({ name: "Milk" }), after: null })];
        const doc: m.Doc = { ...added, createdBy: s.by, ...by };
        const add = entry({ before: null, after: whole(added) });
        return [{ op: "set", path, data: doc }, count(1, 0), add];
    }
    const had = item.have === true;
    if (s.v % 3 === 0) {
        const gone = entry({ before: whole(item), after: null });
        return [{ op: "delete", path, data: {} }, count(-1, had ? -1 : 0), gone];
    }
    if (s.v % 3 === 1) {
        const after = new m.Fields({ name: s.name || "Rye" });
        const renamed = entry({ before: new m.Fields({ name: item.name ?? "" }), after });
        return [{ op: "update", path, data: { ...after.of, ...by } }, renamed];
    }
    // H18: a tick's entry holds the item's name as its writer saw it, never compared with the item's; without one it is
    // refused.
    const ticked = entry({
        before: new m.Fields({ have: had }),
        after: new m.Fields({ have: !had }),
        ...(s.name ? { name: s.name } : {}),
    });
    return [{ op: "update", path, data: { have: !had, ...by } }, count(0, had ? -1 : 1), ticked];
}

// Every read of the history: the logs, one by one and from each time on that the rules compare with, and the entries
// of each log that has some, whole, from each such time on and one by one.
export function reads(world: m.World): m.Request[] {
    const list = world.get(LIST);
    const times = [m.T0, list?.createdAt, list?.historyFrom].filter((t) => t instanceof Date);
    const all = (path: string): m.Request[] =>
        times.map((from): m.Request => ({ op: "list", path, from }));
    const get = (path: string): m.Request => ({ op: "get", path });
    const written = LOGS.filter((log) => under(world, log).length > 0);
    return [
        ...[...LOGS.map(get), ...all(`${LIST}/history`)],
        ...written.flatMap((log): m.Request[] => [
            ...[{ op: "list" as const, path: `${log}/changes` }, ...all(`${log}/changes`)],
            ...under(world, log).map(get),
        ]),
    ];
}

// The request of a step in `world`, its `n`-th; "member" is the household's (its own tests cover it): rules off.
function request(world: m.World, s: Step, n: number): [string, m.Request] {
    const list = world.get(LIST);
    const pool = kinds(list);
    const kind = pool[s.op % pool.length] ?? "read";
    const own = LOGS.find((g) => world.get(g)?.uid === s.by);
    const log = (s.log > 1 ? own : undefined) ?? LOGS[s.log % 4] ?? "";
    const one = (op: m.Write["op"], path: string, data: m.Doc = {}): m.Request => ({
        op: "commit",
        writes: [{ op, path, data }],
    });
    const now = (data: m.Doc): m.Request => one("update", LIST, { ...data, updatedAt: m.NOW });
    const pick = <T>(all: readonly T[]): T | undefined => all[s.v % (all.length || 1)];
    const read = pick(reads(world)) ?? { op: "get", path: LIST };
    const entry = pick(LOGS.flatMap((g) => under(world, g)));
    const guest = m.member(H1, s.v % 2 ? CAROL : DAN);
    // An older version's share, without the keys, is refused on a list with a history (H13).
    const past = list && "historyFrom" in list && s.v % 4 > 0;
    const start: m.Doc = past ? { historyFrom: m.NOW, historyPrivate: true } : {};
    const requests: Record<string, () => m.Request> = {
        entry: () => ({ op: "commit", writes: change(world, s, log, h.itemId(`e${String(n)}`)) }),
        make: () => one("set", log, { uid: s.by, since: m.NOW }),
        close: () => one("update", log, { uid: null, until: m.NOW }),
        reopen: () => one("update", log, { uid: s.by, until: m.NOW }),
        member: () =>
            world.has(guest)
                ? one("delete", guest)
                : one("set", guest, { ...MEMBER, joinedAt: m.NOW }),
        share: () => now(list?.sharedWith ? { sharedWith: null } : { sharedWith: H1, ...start }),
        start: () => now({ historyFrom: m.NOW }),
        flag: () => now({ deleting: true }),
        erase: () => one("delete", entry ?? `${log}/changes/${ITEMS[0] ?? ""}`),
        drop: () => one("delete", s.log > 3 && entry ? logOf(entry) : log),
        clear: () => now({ historyCleared: true }),
        remove: () => one("delete", LIST),
        again: () =>
            one("set", LIST, {
                ...{ ...LISTED, createdBy: s.by, sharedWith: null },
                ...{ createdAt: m.NOW, updatedAt: m.NOW },
            }),
        read: () => read,
    };
    return [kind, (requests[kind] ?? requests.read ?? (() => read))()];
}

// What a run remembers of its entries: whom one is kept for, the list's creator at the first share after it, or nobody
// once its list is gone; and the ones left behind without their log, which whoever makes it again may read and leave
// behind once more (accepted, PLAN 3.1, the delete row).
export type Memory = { hidden: Map<string, string | null>; loose: Set<string> };
function remember({ hidden, loose }: Memory, now: m.World, next: m.World): void {
    const [list, after] = [now.get(LIST), next.get(LIST)];
    const shared = !!after?.sharedWith && !list?.sharedWith;
    for (const entry of LOGS.flatMap((g) => under(next, g))) {
        if (!next.has(logOf(entry))) loose.add(entry);
        if (list && !after) hidden.set(entry, null);
        if (shared && !hidden.has(entry)) hidden.set(entry, String(list?.createdBy));
    }
}

// What an allowed request of `by` broke, or null.
export function breach(
    { hidden, loose }: Memory,
    [now, next]: [m.World, m.World],
    by: string,
    r: m.Request,
): string | null {
    const kept = (e: string): boolean => hidden.has(e) && hidden.get(e) !== by;
    if (r.op !== "commit") {
        const from = r.op === "list" ? (r.from?.getTime() ?? -1) : -1;
        const late = (e: string): boolean => Number(now.get(e)?.at) >= from;
        const seen = r.op === "get" ? [r.path] : under(now, r.path).filter(late);
        const theirs = (e: string): boolean =>
            e.includes("/changes/") && kept(e) && now.get(logOf(e))?.uid !== by;
        // A query of the logs returns no entry.
        const entries = r.path.endsWith("/history") ? [] : seen.filter(theirs);
        return entries.length > 0
            ? "an entry from before historyFrom reached another member"
            : null;
    }
    for (const log of LOGS.filter((g) => now.has(g))) {
        const [had, has] = [under(now, log), under(next, log)];
        const dropped = !next.has(log);
        const [uid, after] = [now.get(log)?.uid, next.get(log)?.uid];
        if (uid === null) {
            if (has.some((e) => !had.includes(e))) return "a closed log took an entry";
            if (!dropped && after !== null) return "a closed log got a uid again";
        }
        // So whoever's uid is on a log wrote its entries, as the reads take it, all but those left behind.
        if (!dropped && after !== uid && after !== null) return "a log went to someone else";
        const fewer = dropped || had.some((e) => !has.includes(e));
        if (fewer && !now.get(LIST)?.deleting) return "a log lost an entry while its list stays";
        if (dropped && has.some((e) => kept(e) && !loose.has(e)))
            return "a log went before an entry only the creator reads";
    }
    return null;
}

// A run: each step's request judged in the world now, `at` the time of an allowed one, which replaces its request
// times in the world after it. The first breach ends it.
export type Judge = (
    now: m.World,
    caller: m.Caller,
    r: m.Request,
    kind: string,
    memory: Memory,
) => Promise<{ got: h.Outcome; at: Date }>;
export async function play(steps: readonly Step[], judge: Judge): Promise<m.World> {
    let now = START;
    const memory: Memory = { hidden: new Map(OLDER.map((e) => [e, BOB])), loose: new Set() };
    for (const [n, s] of steps.entries()) {
        const [kind, r] = request(now, s, n);
        const { got, at } = await judge(now, { uid: s.by, auth: "verified" }, r, kind, memory);
        if (got === "denied") continue;
        const next = r.op === "commit" ? settle(m.apply(now, r.writes), at) : now;
        const broken = kind === "member" ? null : breach(memory, [now, next], s.by, r);
        if (broken !== null) throw new Error(`${broken}: step ${String(n)}, ${kind} by ${s.by}`);
        remember(memory, now, next);
        now = next;
    }
    return now;
}

const settle = (w: m.World, at: Date): m.World =>
    new Map(
        [...w].map(([p, d]) => [
            p,
            Object.fromEntries(Object.entries(d).map(([k, v]) => [k, v === m.NOW ? at : v])),
        ]),
    );

// The runs on `rules`: the emulator's verdict on each request must be the model's, unless `model` is false: then
// only a breach ends a run (the negative cases).
export async function histories(
    rules: string,
    params: fc.Parameters<[Step[]]>,
    model = true,
): Promise<void> {
    const env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules } });
    try {
        const users = [BOB, CAROL, DAN, ALICE];
        const clients = new Map(users.map((u) => [u, h.connect(env, u).verified]));
        await env.withSecurityRulesDisabled(async (ctx) => {
            const admin = ctx.firestore();
            // The request time of an allowed commit, from a document that has it; a delete alone has none.
            const time = async (r: m.Request): Promise<Date> => {
                for (const w of r.op === "commit" ? r.writes : []) {
                    const key = Object.keys(w.data).find((k) => w.data[k] === m.NOW);
                    if (key === undefined) continue;
                    const at: unknown = (await admin.doc(w.path).get()).get(key);
                    if (at instanceof firebase.firestore.Timestamp) return at.toDate();
                }
                return m.T0;
            };
            const judge: Judge = async (now, caller, r, kind) => {
                const db = kind === "member" ? admin : clients.get(caller.uid);
                if (db === undefined) throw new Error(`no client for ${caller.uid}`);
                const got = await h.outcome(send(db, r));
                const want = kind === "member" ? got : m.decide(now, caller, r);
                if (model && got !== want) {
                    const rows = m.explain(now, caller, r);
                    const text = JSON.stringify({ caller, r, rows, world: [...now] }, symbols);
                    throw new Error(`the emulator says ${got}, the model ${want}: ${text}`);
                }
                return { got, at: got === "allowed" ? await time(r) : m.T0 };
            };
            const run = async (steps: Step[]): Promise<void> => {
                await env.clearFirestore();
                const seed = admin.batch();
                for (const [path, doc] of START) seed.set(admin.doc(path), sdk(doc));
                await seed.commit();
                await play(steps, judge);
            };
            await fc.assert(fc.asyncProperty(runs, run), { includeErrorInReport: true, ...params });
        });
    } finally {
        await env.cleanup();
    }
}
