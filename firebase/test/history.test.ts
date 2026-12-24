import {
    assertFails,
    assertSucceeds,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import { spawnSync } from "node:child_process";
import * as fs from "node:fs";
import * as path from "node:path";
import * as h from "./harness";
import { account, report, run, target, tryHistory } from "./history-try";

// M3-06, the history spike (docs/milestones/M3.md H7 to H11, H15; docs/adr/0006-history-logs.md): the block of
// history-try.rules on top of firestore.rules, never deployed; M3-08 and M3-09 move it there with full tests.
// trace: M3-06 M3-24.9
type Fields = Record<string, unknown>;
type Clients = Record<h.Client, h.Db>;
type Query = firebase.firestore.Query;
const TRY = fs.readFileSync(path.join(__dirname, "history-try.rules"), "utf8");
const BLOCK = /\/\/ history: begin\n([\s\S]*)\/\/ history: end/.exec(TRY)?.[1] ?? "";
const RULES = h.underDocuments(h.RULES, `\n${BLOCK}`);
let env: RulesTestEnvironment;
let alice: Clients;
let bob: Clients;
let carol: Clients;
let eve: Clients;
let rita: Clients;

// Alice made LIST and shared it with HOME, bob's household; carol is a member, rita was removed, eve a stranger.
const [ALICE, BOB, RITA, HOME] = [h.UID, "bob", "rita", "household00000000001"];
const LIST = "list0000000000000001";
const FROM = Date.UTC(2026, 0, 2); // historyFrom
const NOW = firebase.firestore.FieldValue.serverTimestamp();
const increment = (n: number): unknown => firebase.firestore.FieldValue.increment(n);
const at = (ms: number): firebase.firestore.Timestamp =>
    firebase.firestore.Timestamp.fromMillis(FROM + ms);
const item = (n: number): string => `lists/${LIST}/items/${h.itemId(String(n))}`;
// A log's id is 20 letters or digits and says nothing of its writer, whose uid is in its document (H7, H8). Here
// it is a name filled up with zeros: that of a person's first log is their uid.
const log = (name: string): string => `lists/${LIST}/history/${name.padEnd(20, "0")}`;
const [OLD, CLOSED] = ["bobOld", "closed"]; // bob's from before the share, still open; one with no uid any more
const cid = (n: number): string => `${String(n).padStart(8, "0")}${"x".repeat(12)}`;
const entryId = (name: string, n: number): string => `${log(name)}/changes/${cid(n)}`;
const entry = (after: Fields | null, more: Fields = {}, n = 1): Fields => ({
    ...{ item: h.itemId(String(n)), before: { name: "Milk" }, after, at: NOW, base: null, ...more },
});
const PLAIN: Fields = {
    ...{ kind: "PLAIN", name: "List", createdBy: ALICE, sharedWith: HOME, schemaVersion: 1 },
    ...{ createdAt: at(0), updatedAt: at(0), itemCount: 1, haveCount: 0 },
};
const list = (more: Fields = {}): Fields => ({ ...PLAIN, historyFrom: at(0), ...more });
const by = (uid: string, fields: Fields): Fields => ({ ...fields, updatedAt: NOW, updatedBy: uid });
// A log holds entries 1 to 4: long before the share, 1 ms before it, at it and 1 ms after it; without those
// from before its `since`.
const TIMES = [-1000, -1, 0, 1];
const logOf = (name: string, uid = name, since = -1000): Record<string, Fields> => ({
    [log(name)]: { uid, since: at(since) },
    ...Object.fromEntries(
        TIMES.map((t, i): [string, Fields] => [
            entryId(name, i + 1),
            entry({}, { at: at(t) }),
        ]).slice(TIMES.findIndex((t) => t >= since)),
    ),
});
const member = (joined: number): Fields => ({ role: "member", joinedAt: at(joined) });
const opened = (uid: string): Fields => ({ uid, since: NOW });

async function seed(docs: Record<string, Fields>): Promise<void> {
    await env.withSecurityRulesDisabled(async (admin) => {
        const batch = admin.firestore().batch();
        for (const [p, data] of Object.entries(docs)) batch.set(admin.firestore().doc(p), data);
        await batch.commit();
    });
}
// The data of one document, or undefined, as the list's creator reads it.
const stored = async (p: string): Promise<unknown> => (await alice.verified.doc(p).get()).data();
const changes = (db: h.Db, name: string): Query => db.collection(`${log(name)}/changes`);
const inOrder = (db: h.Db, name: string): Query => changes(db, name).orderBy("at");
const logs = (db: h.Db): Query => db.collection(`lists/${LIST}/history`);
// Closing a log (H9): one write takes the uid out.
const close = (db: h.Db, name: string, more: Fields = {}): Promise<void> =>
    db.doc(log(name)).update({ uid: null, until: NOW, ...more });
// The running numbers of a query's entries, in the order of its result.
const numbers = (result: firebase.firestore.QuerySnapshot): number[] =>
    result.docs.map((d) => Number(d.id.slice(0, 8)));
type Write = [path: string, data: Fields | null, op?: "set"]; // null: a delete; else an update
async function commit(db: h.Db, writes: Write[]): Promise<void> {
    const batch = db.batch();
    for (const [p, data, op] of writes) {
        if (data === null) batch.delete(db.doc(p));
        else if (op === "set") batch.set(db.doc(p), data);
        else batch.update(db.doc(p), data);
    }
    await batch.commit();
}
const gone = (p: string): Write => [p, null];
// A counted write (M3.md H2) of item `n` by `uid`, with entry `id` in their log: a tick or a removal of item 1
// (an update or a delete), else a new item 2 of `adder`; the counts by `items` and `haves`.
const ADD: Fields = { name: "Bread", have: false, createdAt: at(0) };
type Counted = [after: Fields | null, items: number, haves: number, adder?: string];
function counted(db: h.Db, uid: string, write: Counted, id = 5, more: Fields = {}): Promise<void> {
    const [after, items, haves, adder] = write;
    const n = adder === undefined ? 1 : 2;
    const counts = { itemCount: increment(items), haveCount: increment(haves), updatedAt: NOW };
    const data = after && by(uid, adder === undefined ? after : { ...after, createdBy: adder });
    return commit(db, [
        adder === undefined ? [item(n), data] : [item(n), data, "set"],
        [`lists/${LIST}`, { ...counts, countedItem: h.itemId(String(n)) }],
        [entryId(uid, id), entry(after, more, n), "set"],
    ]);
}
const TICK: Counted = [{ have: true }, 0, 1];
const UNTICK: Counted = [{ have: false }, 0, -1];
// A rename of item 1 with its entry `n`, in the log `into`.
const rename = (db: h.Db, uid: string, n: number, name: string, more: Fields = {}, into = uid) =>
    commit(db, [
        [item(1), by(uid, { name })],
        [entryId(into, n), entry({ name }, more), "set"],
    ]);

beforeAll(async () => {
    env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules: RULES } });
}, h.SETUP_TIMEOUT);
afterAll(async () => {
    await env.cleanup();
});
// New clients for each test, so none starts with another's cache or network state.
beforeEach(async () => {
    alice = h.connect(env);
    bob = h.connect(env, BOB);
    carol = h.connect(env, "carol");
    eve = h.connect(env, "eve");
    rita = h.connect(env, RITA);
    await env.clearFirestore();
    await seed({
        [`households/${HOME}`]: { name: "Home", createdBy: BOB, ownerUid: BOB, deleted: false },
        [`households/${HOME}/members/${ALICE}`]: member(-2000),
        [`households/${HOME}/members/${BOB}`]: { ...member(-2000), role: "owner" },
        [`households/${HOME}/members/carol`]: member(-2000),
        [`lists/${LIST}`]: list(),
        [item(1)]: {
            ...ADD,
            ...{ name: "Milk", createdBy: ALICE, updatedAt: at(0), updatedBy: ALICE },
        },
        ...logOf(ALICE),
        ...logOf(BOB, BOB, 0),
        ...logOf(OLD, BOB),
        ...logOf(RITA),
        ...logOf(CLOSED),
        [log(CLOSED)]: { uid: null, since: at(-1000), until: at(2) },
    });
});

test("every allow statement of the block requires signedIn()", () => {
    expect(h.withoutSignedIn(RULES)).toEqual([]);
    expect(h.withoutSignedIn(TRY)).toEqual([]);
});

describe("reading a log", () => {
    // On the list and the log alone (H15), so also after leaving, here with the household gone too.
    test("verified only: my own open log whole, newest first, without a range; not once closed", async () => {
        await seed({ [`households/${HOME}`]: { deleted: true } });
        for (const [who, name] of [
            [bob, OLD],
            [rita, RITA],
        ] as const) {
            const mine = (db: h.Db): Query => changes(db, name).orderBy("at", "desc");
            await h.verifiedOnly(who, (db) => mine(db).get());
            expect(numbers(await mine(who.verified).get())).toEqual([4, 3, 2, 1]);
            await close(who.verified, name);
            await assertFails(mine(who.verified).get());
        }
    });

    // Every shape M3-16 needs: from the share on, a window, newest first with a limit (the next page is below).
    const from = (q: Query, ms = 0): Query => q.where("at", ">=", at(ms));
    const newest = (q: Query): Query => from(q).orderBy("at", "desc");
    test.each<[string, number[], (q: Query) => Query]>([
        ["from historyFrom on", [3, 4], (q) => from(q)],
        ["later than historyFrom", [4], (q) => q.where("at", ">", at(0))],
        ["a window", [3], (q) => from(q).where("at", "<", at(1))],
        ["newest first, limited", [4], (q) => newest(q).limit(1)],
    ])(
        "verified only: a member, another's, a former member's or a closed log, %s",
        async (_, ids, shape) => {
            for (const name of [ALICE, RITA, CLOSED]) {
                await h.verifiedOnly(carol, (db) => shape(changes(db, name)).get());
                expect(numbers(await shape(changes(carol.verified, name)).get())).toEqual(ids);
            }
        },
    );

    test.each<[string, (q: Query) => Query]>([
        ["no start", (q) => q],
        ["newest first without a start", (q) => q.orderBy("at", "desc").limit(1)],
        ["a start 1 ms before historyFrom", (q) => from(q, -1)],
        ["a cursor as its only start", (q) => q.orderBy("at").startAt(at(0))],
        ["only an end", (q) => q.where("at", "<=", at(1))],
    ])("denied: a member's query of another's log with %s", async (_, shape) => {
        for (const name of [ALICE, RITA, CLOSED])
            await assertFails(shape(changes(carol.verified, name)).get());
    });

    test("a member gets one entry of another's log at historyFrom, not 1 ms before it", async () => {
        const db = carol.verified;
        await assertSucceeds(db.doc(entryId(ALICE, 3)).get());
        await assertFails(db.doc(entryId(ALICE, 2)).get());
    });

    test("a share that sets historyFrom again hides what was readable; the creator reads all", async () => {
        await assertSucceeds(from(changes(carol.verified, BOB)).get());
        await seed({ [`lists/${LIST}`]: list({ historyFrom: at(1) }) });
        await assertFails(from(changes(carol.verified, BOB)).get());
        for (const name of [OLD, CLOSED])
            await h.verifiedOnly(alice, (db) => changes(db, name).get());
    });

    test("denied: a stranger, and another member on a list without historyFrom", async () => {
        await assertFails(from(changes(eve.verified, ALICE)).get());
        await seed({ [`lists/${LIST}`]: PLAIN });
        await assertFails(from(changes(carol.verified, ALICE)).get());
        await assertSucceeds(changes(bob.verified, OLD).get());
    });

    test("the logs of a list are found by a member; by someone who left only their own", async () => {
        await h.verifiedOnly(carol, (db) => logs(db).get());
        await h.verifiedOnly(rita, (db) => logs(db).where("uid", "==", RITA).get());
        await assertFails(logs(rita.verified).get());
        await assertFails(logs(rita.verified).where("uid", "==", null).get());
        await assertFails(logs(eve.verified).where("uid", "==", RITA).get());
    });
});

describe("writing an entry with its change", () => {
    test.each<[string, Counted]>([
        ["a tick", TICK],
        ["an add", [{ ...ADD, createdAt: NOW }, 1, 0, BOB]],
        ["an Undo of a removal", [ADD, 1, 0, "carol"]],
        ["a removal", [null, -1, 0]],
    ])("verified only: %s, counted, and its entry", async (_, write) => {
        await h.verifiedOnly(bob, (db) => counted(db, BOB, write));
        expect(await stored(entryId(BOB, 5))).toBeDefined();
    });

    test("a second tick is denied and leaves no entry", async () => {
        await counted(bob.verified, BOB, TICK);
        await assertFails(counted(alice.verified, ALICE, TICK));
        expect(await stored(entryId(ALICE, 5))).toBeUndefined();
        expect(await stored(`lists/${LIST}`)).toMatchObject({ haveCount: 1 });
    });

    test.each(["undoes", "redoes"])("denied: %s of a change not in my log", async (key) => {
        const back: Fields = { [key]: cid(5) };
        await counted(alice.verified, ALICE, TICK);
        await assertFails(counted(bob.verified, BOB, TICK));
        await assertFails(counted(bob.verified, BOB, UNTICK, 6, back));
        expect(await stored(item(1))).toMatchObject({ have: true });
        await h.verifiedOnly(alice, (db) => counted(db, ALICE, UNTICK, 6, back));
    });

    test("denied, with its edit: an entry in another's log", async () => {
        await assertFails(rename(bob.verified, BOB, 5, "Oat milk", {}, ALICE));
        expect(await stored(item(1))).toMatchObject({ name: "Milk" });
    });

    test.each<[string, Fields]>([
        ["an after with one wrong field", { after: { name: "Oat milk", have: true } }],
        ["a removal while the item stays", { after: null }],
        ["a phone's own time", { at: at(9) }],
    ])("denied, with its edit: %s", async (_, wrong) => {
        await assertFails(rename(bob.verified, BOB, 5, "Oat milk", wrong));
        await assertSucceeds(rename(bob.verified, BOB, 5, "Oat milk"));
    });

    test("denied: a log or an entry on a deleting list or one without a history", async () => {
        const alone = (who: Clients, name: string): Promise<void> =>
            who.verified.doc(entryId(name, 5)).set(entry({ name: "Milk" }));
        for (const state of [list({ deleting: true }), PLAIN]) {
            await seed({ [`lists/${LIST}`]: state });
            await assertFails(alone(bob, BOB));
            await assertFails(alone(alice, ALICE));
            await assertFails(carol.verified.doc(log("carol")).set(opened("carol")));
        }
        await seed({ [`lists/${LIST}`]: list(), ...logOf("eve", "eve", 0) });
        await assertFails(alone(eve, "eve"));
        await seed({ [`lists/${LIST}`]: list({ sharedWith: null }) });
        await assertFails(alone(bob, BOB));
        await seed({ [`lists/${LIST}`]: list(), [`households/${HOME}`]: { deleted: true } });
        await assertFails(alone(bob, BOB));
        await seed({ [`households/${HOME}`]: { deleted: false } });
        await assertSucceeds(alone(bob, BOB));
        await assertSucceeds(alone(alice, ALICE));
    });

    test("denied: no log document yet, a stranger's, one made anew, a changed entry", async () => {
        const mine = opened("carol");
        await assertFails(rename(carol.verified, "carol", 5, "Oat milk"));
        await h.verifiedOnly(carol, (db) => db.doc(log("carol")).set(mine));
        await assertSucceeds(rename(carol.verified, "carol", 5, "Oat milk"));
        await assertFails(carol.verified.doc(log("carol")).set(mine));
        await assertFails(eve.verified.doc(log("eve")).set(opened("eve")));
        await assertFails(bob.verified.doc(entryId(BOB, 3)).update({ at: NOW }));
    });

    test.each<[string, Fields]>([
        ["another's uid", { ...opened(BOB) }],
        ["no uid", { since: NOW }],
        ["a uid of null", { uid: null, since: NOW }],
        ["a phone's own time", { uid: "carol", since: at(9) }],
        ["an until", { ...opened("carol"), until: NOW }],
        ["another key", { ...opened("carol"), name: "Carol" }],
    ])("denied: a new log with %s", async (_, data) => {
        await assertFails(carol.verified.doc(log("carol")).set(data));
    });

    test("a log's id is 20 letters or digits, never the uid", async () => {
        const uid = "Uid4567890123456789012345678"; // 28, as Firebase Auth makes them
        await seed({ [`households/${HOME}/members/${uid}`]: member(0) });
        const db = h.connect(env, uid).verified;
        const make = (id: string): Promise<void> =>
            db.doc(`lists/${LIST}/history/${id}`).set(opened(uid));
        const id = uid.slice(0, 20);
        for (const wrong of [uid, id.slice(1), `${id}0`, `${id.slice(1)}-`])
            await assertFails(make(wrong));
        await assertSucceeds(make(id));
    });

    test("denied, with its edit: an entry into my closed log; a new log takes it", async () => {
        await close(bob.verified, BOB);
        await assertFails(rename(bob.verified, BOB, 5, "Oat milk"));
        expect(await stored(item(1))).toMatchObject({ name: "Milk" });
        await bob.verified.doc(log("bobNew")).set(opened(BOB));
        await assertSucceeds(rename(bob.verified, BOB, 5, "Oat milk", {}, "bobNew"));
    });

    test("denied, with its edit: my own log from before I joined or before the share", async () => {
        const joined = (ms: number): Promise<void> =>
            seed({ [`households/${HOME}/members/${BOB}`]: member(ms) });
        const edit = (into: string): Promise<void> =>
            rename(bob.verified, BOB, 5, "Oat milk", {}, into);
        await assertFails(edit(OLD));
        await joined(1);
        await assertFails(edit(BOB));
        expect(await stored(item(1))).toMatchObject({ name: "Milk" });
        await joined(0);
        await assertSucceeds(edit(BOB));
    });

    test("the creator's log goes on over a share, whenever they joined", async () => {
        await seed({
            [`lists/${LIST}`]: list({ historyFrom: at(9) }),
            [`households/${HOME}/members/${ALICE}`]: member(9),
        });
        await assertSucceeds(rename(alice.verified, ALICE, 5, "Oat milk"));
    });

    test.each(["undoes", "redoes"])("denied: %s of a change in my other log", async (key) => {
        await seed(logOf("bobTwo", BOB, 0));
        await rename(bob.verified, BOB, 5, "Oat milk");
        const back = (into: string): Promise<void> =>
            rename(bob.verified, BOB, 6, "Milk", { [key]: cid(5) }, into);
        await assertFails(back("bobTwo"));
        await assertSucceeds(back(BOB));
    });

    test("two blind renames: the winner finds the other name in the other log", async () => {
        const db = bob.verified;
        await db.doc(item(1)).get();
        await db.disableNetwork();
        const blind = rename(db, BOB, 5, "Skimmed milk", { base: at(0) });
        await rename(alice.verified, ALICE, 5, "Oat milk", { base: at(0) });
        await db.enableNetwork();
        await blind;
        expect(await stored(item(1))).toMatchObject({ name: "Skimmed milk" });
        const mine: unknown = (await db.doc(entryId(BOB, 5)).get()).get("at");
        const window = changes(db, ALICE).where("at", ">", at(1)).where("at", "<=", mine);
        expect((await window.get()).docs.map((d) => d.data())).toMatchObject([
            { before: { name: "Milk" }, after: { name: "Oat milk" } },
        ]);
    });
});

describe("the offline queue (JS SDK) and the order (at, then id)", () => {
    test("two phones, both offline, each make a log: every change arrives, and both logs are mine", async () => {
        const phones: [string, h.Db][] = [
            ["phoneA", bob.verified],
            ["phoneB", h.connect(env, BOB).verified],
        ];
        await Promise.all(phones.map(([, db]) => db.disableNetwork()));
        const queued = phones.flatMap(([name, db]) => [
            db.doc(log(name)).set(opened(BOB)),
            rename(db, BOB, 1, name, {}, name),
        ]);
        await Promise.all(phones.map(([, db]) => db.enableNetwork()));
        await Promise.all(queued);
        const mine = await logs(bob.verified).where("uid", "==", BOB).get({ source: "server" });
        expect(mine.docs.map((d) => d.ref.path)).toEqual([BOB, OLD, "phoneA", "phoneB"].map(log));
        for (const [name] of phones)
            expect(numbers(await inOrder(alice.verified, name).get())).toEqual([1]);
    });

    test("an entry not sent yet is in the query without a range, not in one with it (H10)", async () => {
        const db = bob.verified;
        await inOrder(db, BOB).get();
        await db.disableNetwork();
        const queued = rename(db, BOB, 5, "Oat milk");
        const cached = async (q: Query): Promise<number[]> =>
            numbers(await q.get({ source: "cache" }));
        expect(await cached(inOrder(db, BOB))).toEqual([3, 4, 5]);
        expect(await cached(inOrder(db, BOB).where("at", ">=", at(0)))).toEqual([3, 4]);
        await db.enableNetwork();
        await queued;
    });

    test("50 changes made offline arrive in the order they were made", async () => {
        const db = bob.verified;
        await db.disableNetwork();
        const queued = Array.from({ length: 50 }, (_, i) =>
            rename(db, BOB, i + 5, `n${String(i)}`),
        );
        await db.enableNetwork();
        await Promise.all(queued);
        const result = await inOrder(bob.verified, BOB).get({ source: "server" });
        expect(numbers(result)).toEqual(Array.from({ length: 52 }, (_, i) => i + 3));
        expect(result.docs.slice(2).map((d): unknown => d.get("after.name"))).toEqual(
            Array.from({ length: 50 }, (_, i) => `n${String(i)}`),
        );
    });

    test("entries of one millisecond sort by the running number in their id, also across pages", async () => {
        for (const n of [7, 12, 5, 100])
            await seed({ [entryId(BOB, n)]: entry({}, { at: at(5) }) });
        const db = bob.verified;
        expect(numbers(await inOrder(db, BOB).startAt(at(5)).get())).toEqual([5, 7, 12, 100]);
        const member = changes(carol.verified, BOB).where("at", ">=", at(0));
        const page = await member.orderBy("at", "desc").limit(3).get();
        expect(numbers(page)).toEqual([100, 12, 7]);
        const next = page.query.startAfter(page.docs[2]);
        expect(numbers(await next.get())).toEqual([5, 4, 3]);
    });

    test("pending entries sort last, in their order, also when the phone's clock is behind", async () => {
        const db = bob.verified;
        const ahead = firebase.firestore.Timestamp.fromMillis(Date.now() + 3_600_000);
        await seed({ [entryId(BOB, 5)]: entry({}, { at: ahead }) });
        await inOrder(db, BOB).get();
        await db.disableNetwork();
        const queued = [6, 7, 8].map((n) => rename(db, BOB, n, `n${String(n)}`));
        const cached = await inOrder(db, BOB).get({ source: "cache" });
        expect(numbers(cached)).toEqual([3, 4, 5, 6, 7, 8]);
        expect(cached.docs.map((d) => d.metadata.hasPendingWrites).indexOf(true)).toBe(3);
        await db.enableNetwork();
        await Promise.all(queued);
    });
});

describe("closing a log (H9)", () => {
    test("verified only: my own on its document alone (I left, the list is gone); its entries stay", async () => {
        await close(bob.verified, OLD);
        expect(await stored(log(OLD))).toMatchObject({ uid: null, since: at(-1000) });
        expect(numbers(await inOrder(alice.verified, OLD).get())).toEqual([1, 2, 3, 4]);
        await env.withSecurityRulesDisabled((a) => a.firestore().doc(`lists/${LIST}`).delete());
        await h.verifiedOnly(rita, (db) => close(db, RITA));
    });

    test("verified only: a former member's, by a member and by the list's creator", async () => {
        for (const who of [carol, alice]) {
            await h.verifiedOnly(who, (db) => close(db, RITA));
            await seed(logOf(RITA));
        }
    });

    test("the list is not shared: its creator closes every other log, nobody else one", async () => {
        await seed({ [`lists/${LIST}`]: list({ sharedWith: null }) });
        await assertFails(carol.verified.doc(log(RITA)).update({ uid: null, until: NOW }));
        for (const name of [BOB, OLD, RITA]) await assertSucceeds(close(alice.verified, name));
    });

    test("denied: a current member's, the creator's, and by a stranger or someone who left", async () => {
        for (const who of [alice, carol]) await assertFails(close(who.verified, BOB));
        await env.withSecurityRulesDisabled((a) =>
            a.firestore().doc(`households/${HOME}/members/${ALICE}`).delete(),
        );
        await assertFails(close(carol.verified, ALICE));
        await seed(logOf("dan"));
        for (const who of [eve, rita]) await assertFails(close(who.verified, "dan"));
        await assertSucceeds(close(carol.verified, "dan"));
    });

    test.each<[string, Fields]>([
        ["another key", { name: "Rita" }],
        ["a phone's own time", { until: at(9) }],
        ["another since", { since: at(-999) }],
        ["another's uid in place of null", { uid: "carol" }],
    ])("denied: closing my own or a former member's log with %s", async (_, wrong) => {
        for (const [who, name] of [
            [bob, OLD],
            [carol, RITA],
        ] as const) {
            await assertFails(close(who.verified, name, wrong));
            await assertFails(who.verified.doc(log(name)).update({ uid: null }));
            await assertSucceeds(close(who.verified, name));
        }
    });

    test("denied: closing a log twice, and a uid put back, mine or another's", async () => {
        await close(bob.verified, BOB);
        for (const who of [alice, bob, carol])
            for (const name of [BOB, CLOSED]) {
                const doc = who.verified.doc(log(name));
                await assertFails(close(who.verified, name));
                await assertFails(doc.update({ uid: BOB }));
                await assertFails(doc.set({ uid: BOB, since: at(0) }));
                await assertFails(doc.set(opened(BOB)));
            }
    });
});

describe("deleting, only with the list (H11)", () => {
    const all = (name: string): Write[] =>
        [log(name), ...[1, 2, 3, 4].map((n) => entryId(name, n))].map(gone);
    const newer = [
        log(BOB),
        entryId(BOB, 3),
        entryId(BOB, 4),
        entryId(RITA, 3),
        entryId(CLOSED, 4),
    ];

    test("verified only: 10 a page by the creator, 5 by a member from historyFrom on", async () => {
        await seed({ [`lists/${LIST}`]: list({ deleting: true }) });
        await h.verifiedOnly(carol, (db) => commit(db, newer.map(gone)));
        await seed({ ...logOf(RITA), ...logOf(CLOSED) });
        await h.verifiedOnly(alice, (db) => commit(db, [...all(RITA), ...all(CLOSED)]));
        await assertSucceeds(commit(alice.verified, all(ALICE)));
    });

    test("denied while deleting: from before historyFrom by a member, also their own; a stranger", async () => {
        await seed({ [`lists/${LIST}`]: list({ deleting: true }) });
        for (const name of [ALICE, OLD, RITA, CLOSED])
            for (const p of [log(name), entryId(name, 2)])
                await assertFails(bob.verified.doc(p).delete());
        for (const who of [eve, rita])
            for (const p of [log(BOB), entryId(RITA, 4)])
                await assertFails(who.verified.doc(p).delete());
    });

    test("denied while the list is not deleting: anyone's, also my own and a closed one", async () => {
        for (const name of [ALICE, BOB, RITA, CLOSED])
            for (const p of [log(name), entryId(name, 4)])
                for (const who of [alice, bob, rita])
                    await assertFails(who.verified.doc(p).delete());
    });
});

// trace: M3-06.1 M3-24.9
describe("the try on a real project (M3-O8, M3-07): history-try.rules and history-try.ts", () => {
    // The checks that fail on these rules, for two accounts without a verified email.
    const failed = async (rules: string): Promise<string[]> => {
        const projectId = `${h.PROJECT}-try`;
        const other = await initializeTestEnvironment({ projectId, firestore: { rules } });
        try {
            const person = (uid: string) => ({
                uid,
                db: other.authenticatedContext(uid).firestore(),
            });
            const results = await tryHistory(person(ALICE), person(BOB));
            expect(results.length).toBe(9);
            return results.filter((r) => r.got !== r.expected).map((r) => r.check);
        } finally {
            await other.cleanup();
        }
    };

    test(
        "every check passes on the rules file",
        async () => {
            expect(await failed(TRY)).toEqual([]);
        },
        h.SETUP_TIMEOUT,
    );

    // The second is what production would answer if it cannot compare a query's range with a get().
    test.each<[string, string, string, string[]]>([
        [
            "the range condition is gone",
            "time >= list.historyFrom",
            "true",
            ["denied: no start", "denied: a start 1 ms earlier"],
        ],
        [
            "every range is refused",
            "time >= list.historyFrom",
            "false",
            [
                "another log from historyFrom on",
                "another log, a window with both ends",
                "another log, newest first, a page",
                "another log, the next page",
            ],
        ],
        [
            "my own log cannot be closed",
            "resource.data.uid == request.auth.uid || closesFormer",
            "closesFormer",
            ["my own log closed, its list gone"],
        ],
        [
            "closing my own log reads the list",
            "resource.data.uid == request.auth.uid || closesFormer",
            "get(listDoc(lid)).data.createdBy == resource.data.uid || closesFormer",
            ["my own log closed, its list gone"],
        ],
        [
            "a member's own log needs a range too",
            "|| get(logDoc(lid, log)).data.uid == request.auth.uid",
            "",
            ["my own log, a member's, without a range"],
        ],
    ])(
        "fails when %s",
        async (_, from, to, checks) => {
            expect(TRY.split(from).length).toBe(2);
            expect(await failed(TRY.replace(from, to))).toEqual(checks);
        },
        h.SETUP_TIMEOUT,
    );

    test("its functions above the block are those of firestore.rules, but signedIn()", () => {
        const helpers = TRY.slice(0, TRY.indexOf("// history: begin"));
        const functions = [...helpers.matchAll(/ {4}function (\w+)[\s\S]*?\n {4}\}\n/g)];
        expect(functions.length).toBe(helpers.match(/\bfunction\b/g)?.length);
        const changed = functions.filter((f) => !h.RULES.includes(f[0])).map((f) => f[1]);
        expect(changed).toEqual(["signedIn"]);
    });

    test("it needs a project id and a key, and never runs on Tally's own project", () => {
        expect(() => target(["tally-c1a15", "key"])).toThrow("never on Tally's own project");
        for (const args of [[], ["try-123"], ["try-123", "key", "more"]])
            expect(() => target(args)).toThrow("usage");
        expect(target(["try-123", "key"])).toEqual({ projectId: "try-123", apiKey: "key" });
    });

    test("a key of another project: the account made there is deleted and the try stops", async () => {
        let deleted = 0;
        const user = {
            uid: ALICE,
            getIdTokenResult: () => Promise.resolve({ claims: { aud: "try-123" } }),
            delete: () => Promise.resolve(void (deleted += 1)),
        };
        expect(await account(user, "try-123")).toBe(ALICE);
        expect(deleted).toBe(0);
        await expect(account(user, "try-456")).rejects.toThrow("the key is of project try-123");
        expect(deleted).toBe(1);
    });

    test("it reports each check, and exits 1 when one fails", () => {
        const good = { check: "a", expected: "n1", got: "n1" };
        const bad = { check: "b", expected: "n1 n2", got: "permission-denied" };
        expect(report([good])).toEqual({ lines: ["ok   a"], exitCode: 0 });
        expect(report([bad, good])).toEqual({
            lines: ["FAIL b: expected n1 n2, got permission-denied", "ok   a"],
            exitCode: 1,
        });
    });

    test("a setup that fails is no answer of a query: one line says so, and exit 1", async () => {
        const nobody = (): Promise<never> => Promise.reject(new Error("no sign-in"));
        expect(await run(["try-123", "key"], nobody)).toEqual({
            lines: ["FAIL the setup, before any check: Error: no sign-in"],
            exitCode: 1,
        });
        await expect(run(["tally-c1a15", "key"], nobody)).rejects.toThrow("never on Tally's");
    });

    test("it starts under plain node, as M3-07 runs it", () => {
        const script = path.join(__dirname, "history-try.ts");
        const ran = spawnSync(process.execPath, [script, "try-123"], { encoding: "utf8" });
        expect(ran.stderr).toContain("usage: node test/history-try.ts");
        expect(ran.status).toBe(1);
    });
});
