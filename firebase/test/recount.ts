import { initializeTestEnvironment } from "@firebase/rules-unit-testing";
import fc from "fast-check";
import firebase from "firebase/compat/app";
import { sdk } from "./fuzz";
import * as h from "./harness";
import * as m from "./model";

// The recount runs (M2-17, #207, PLAN 3.1 Items): a run is a few steps of the app's batches on one
// list that bob shares with his household, each built from the view of a phone up to 3 steps
// behind (offline), with the counts sent as FieldValue.increment, so a stale tick, delete or Undo
// counts again unless the rules deny it. The model and the rules agree on every batch, and after
// the run the list's counts equal a recount of its items (fuzz.ts covers each row's boundary).
const [BOB, CAROL, ALICE] = ["bob", "carol", "alice"]; // the owner, a member, a stranger
const H1 = "Kq3ZtW9xLm2RbV7nPc4D";
export const LIST = "lists/Pz8YwV2nQs5TxK1mRc7B";
export const RECOUNT_RUNS = 300; // seeds 1 to 3 find the #207 mutants (recount.test.ts) within 275
export const START: m.World = new Map<string, m.Doc>([
    [
        m.household(H1),
        { name: "Home", createdBy: BOB, createdAt: m.T0, ownerUid: BOB, deleted: false },
    ],
    [m.member(H1, BOB), { role: "owner", displayName: "Bob", joinedAt: m.T0 }],
    [m.member(H1, CAROL), { role: "member", displayName: "Carol", joinedAt: m.T0 }],
    [
        LIST,
        {
            ...{ kind: "PLAIN", name: "Food", createdBy: BOB, sharedWith: H1, schemaVersion: 1 },
            ...{ createdAt: m.T0, updatedAt: m.T0, itemCount: 0, haveCount: 0 },
        },
    ],
]);

// A step: what, on which item, by whom, how many steps behind; `have` for an add.
const OPS = ["add", "tick", "delete", "undo", "edit", "anonymise", "share"] as const;
const step = fc.record({
    op: fc.constantFrom(...OPS),
    iid: fc.constantFrom(h.itemId("i1"), h.itemId("i2")),
    by: fc.constantFrom(BOB, CAROL, BOB, CAROL, ALICE), // alice, whom the rules deny, 1 in 5
    have: fc.boolean(),
    behind: fc.nat(3),
});
export type Step = typeof step extends fc.Arbitrary<infer T> ? T : never;
export const runs = fc.array(step, { minLength: 1, maxLength: 20, size: "max" });

type Counts = { items: number; haves: number };
export type Batch = { request: m.Request & { op: "commit" }; counts: Counts | undefined };
// 1 for a had item, else 0; a count down is 0 - had, never -had: the SDK sends increment(-0) as a
// double, which leaves the count no int (the rules deny it).
const had = (d: m.Doc | undefined): number => (d?.have === true ? 1 : 0);
const inc = (n: number): unknown => firebase.firestore.FieldValue.increment(n);

// The adder an Undo writes: `uid` while the view admits it as addedBy does, else null.
function adder(view: m.World, uid: m.Value | undefined, by: string): m.Value {
    const list = view.get(LIST);
    const hid = list?.sharedWith;
    const member = typeof hid === "string" && view.has(m.member(hid, String(uid)));
    return uid === by || uid === list?.createdBy || member ? (uid ?? null) : null;
}

// The app's batch for step `s`, built from the phone's view (`views[0]`, then the views before
// it), its counts resolved against the list now (what the increments do). Per op:
// - add: an item the phone does not see; createdAt a stored time, as OQ-37 allows, so the model's
//   world (every request time stored as T0) holds the emulator's createdAt; counted.
// - tick (or untick) and delete: an item the phone sees; counted.
// - undo: an item the phone saw removed, restored as it last saw it, its adder kept while the view
//   still admits it (the caller, null, the list's creator or a member of its household) and null
//   otherwise, as the app's Undo writes it (PLAN 3.2, L5); counted.
// - edit: a rename of an item it sees; anonymise: the caller's own uids on it nulled (AUTH-04).
// - share: the list shared or no longer shared.
// Nothing to do: undefined.
function batch(views: m.World[], now: m.World, s: Step): Batch | undefined {
    const path = `${LIST}/items/${s.iid}`;
    const [seen, kept] = [views[0]?.get(path), views.find((w) => w.has(path))?.get(path)];
    const view = views[0] ?? START;
    const by: m.Doc = { updatedAt: m.NOW, updatedBy: s.by };
    const own = Object.fromEntries(
        ["createdBy", "updatedBy"].filter((k) => seen?.[k] === s.by).map((k) => [k, null]),
    );
    const shared = view.get(LIST)?.sharedWith;
    const writes: Record<(typeof OPS)[number], [m.Write, Counts?] | undefined> = {
        add: seen
            ? undefined
            : [
                  {
                      op: "set",
                      path,
                      data: {
                          name: "Milk",
                          have: s.have,
                          createdBy: s.by,
                          createdAt: m.T0,
                          ...by,
                      },
                  },
                  { items: 1, haves: s.have ? 1 : 0 },
              ],
        tick: seen && [
            { op: "update", path, data: { have: seen.have !== true, ...by } },
            { items: 0, haves: seen.have === true ? -1 : 1 },
        ],
        delete: seen && [
            { op: "delete", path, data: {} },
            { items: -1, haves: 0 - had(seen) },
        ],
        undo: seen
            ? undefined
            : kept && [
                  {
                      op: "set",
                      path,
                      data: { ...kept, createdBy: adder(view, kept.createdBy, s.by), ...by },
                  },
                  { items: 1, haves: had(kept) },
              ],
        edit: seen && [{ op: "update", path, data: { name: "Oat milk", ...by } }],
        anonymise:
            seen && Object.keys(own).length > 0 ? [{ op: "update", path, data: own }] : undefined,
        share: [
            {
                op: "update",
                path: LIST,
                data: { sharedWith: typeof shared === "string" ? null : H1, updatedAt: m.NOW },
            },
        ],
    };
    const chosen = writes[s.op];
    if (!chosen) return undefined;
    const [write, counts] = chosen;
    if (!counts) return { request: { op: "commit", writes: [write] }, counts };
    const list = now.get(LIST) ?? {};
    const moved = {
        itemCount: Number(list.itemCount) + counts.items,
        haveCount: Number(list.haveCount) + counts.haves,
    };
    const count: m.Write = {
        op: "update",
        path: LIST,
        data: { ...moved, countedItem: s.iid, updatedAt: m.NOW },
    };
    return { request: { op: "commit", writes: [write, count] }, counts };
}

// A run: each step's batch judged against the world now (by the model, or by the emulator checked
// against the model), the world after it the model's apply when allowed, request times stored as T0.
// `stale`: the world changed since the phone's view.
export type Judge = (
    now: m.World,
    caller: m.Caller,
    b: Batch,
    op: string,
    stale: boolean,
) => Promise<h.Outcome>;
export async function play(steps: Step[], judge: Judge): Promise<m.World> {
    const history: m.World[] = [START];
    for (const s of steps) {
        const now = history.at(-1) ?? START;
        const views = history.slice(0, Math.max(1, history.length - s.behind)).reverse();
        const b = batch(views, now, s);
        const caller: m.Caller = { uid: s.by, auth: "verified" };
        const got = b ? await judge(now, caller, b, s.op, views[0] !== now) : "denied";
        history.push(b && got === "allowed" ? settle(m.apply(now, b.request.writes)) : now);
    }
    return history.at(-1) ?? START;
}

const settle = (w: m.World): m.World =>
    new Map(
        [...w].map(([p, d]) => [
            p,
            Object.fromEntries(Object.entries(d).map(([k, v]) => [k, v === m.NOW ? m.T0 : v])),
        ]),
    );

const symbols = (_k: string, v: unknown): unknown => (typeof v === "symbol" ? v.toString() : v);
function disagree(got: string, want: string, now: m.World, c: m.Caller, b: Batch): string {
    const rows = m.explain(now, c, b.request);
    const text = JSON.stringify({ caller: c, request: b.request, rows, world: [...now] }, symbols);
    return `the emulator says ${got}, the model ${want}: ${text}`;
}

// How a list's counts differ from a recount of its stored items; null when they equal it.
export function drift(list: m.Doc | undefined, items: readonly m.Doc[]): string | null {
    if (!list) return "no list";
    const want = {
        itemCount: items.length,
        haveCount: items.filter((d) => d.have === true).length,
    };
    const got = { itemCount: list.itemCount, haveCount: list.haveCount };
    const same = got.itemCount === want.itemCount && got.haveCount === want.haveCount;
    return same ? null : JSON.stringify({ got, want }, symbols);
}

// The batch as the app sends it: the counts as increments.
function send(db: h.Db, b: Batch): Promise<unknown> {
    const out = db.batch();
    for (const { op, path, data } of b.request.writes) {
        const counted =
            path === LIST && b.counts
                ? { itemCount: inc(b.counts.items), haveCount: inc(b.counts.haves) }
                : {};
        if (op === "delete") out.delete(db.doc(path));
        else if (op === "set") out.set(db.doc(path), sdk(data));
        else out.update(db.doc(path), { ...sdk(data), ...counted });
    }
    return out.commit();
}

// The runs on `rules`: each starts from START, the emulator's verdict on each batch must be the
// model's (unless `model` is false: the negative case of the recount), and after the run the
// stored counts must equal a recount of the stored items.
export async function recount(
    rules: string,
    params: fc.Parameters<[Step[]]>,
    model = true,
): Promise<void> {
    firebase.firestore.setLogLevel("error");
    const env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules } });
    try {
        const clients = new Map([BOB, CAROL, ALICE].map((u) => [u, h.connect(env, u).verified]));
        await env.withSecurityRulesDisabled(async (ctx) => {
            const admin = ctx.firestore();
            const run = async (steps: Step[]): Promise<void> => {
                await env.clearFirestore();
                const seed = admin.batch();
                for (const [path, doc] of START) seed.set(admin.doc(path), sdk(doc));
                await seed.commit();
                const judge: Judge = async (now, caller, b) => {
                    const db = clients.get(caller.uid);
                    if (db === undefined) throw new Error(`no client for ${caller.uid}`);
                    const got = await h.outcome(send(db, b));
                    const want = m.decide(now, caller, b.request);
                    if (model && got !== want) throw new Error(disagree(got, want, now, caller, b));
                    return got;
                };
                await play(steps, judge);
                const list = (await admin.doc(LIST).get()).data();
                const items = (await admin.collection(`${LIST}/items`).get()).docs;
                const off = drift(
                    list,
                    items.map((d) => d.data()),
                );
                if (off !== null) throw new Error(`the counts differ from a recount: ${off}`);
            };
            await fc.assert(fc.asyncProperty(runs, run), { includeErrorInReport: true, ...params });
        });
    } finally {
        await env.cleanup();
    }
}
