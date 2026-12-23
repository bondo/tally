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
// trace: M3-06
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

// Alice made LIST and shared it with HOME, bob's household; carol is a member, rita was removed, eve a stranger.
const [ALICE, BOB, RITA, HOME] = [h.UID, "bob", "rita", "household00000000001"];
const LIST = "list0000000000000001";
const FROM = Date.UTC(2026, 0, 2); // historyFrom
const NOW = firebase.firestore.FieldValue.serverTimestamp();
const increment = (n: number): unknown => firebase.firestore.FieldValue.increment(n);
const at = (ms: number): firebase.firestore.Timestamp =>
    firebase.firestore.Timestamp.fromMillis(FROM + ms);
const item = (n: number): string => `lists/${LIST}/items/${h.itemId(String(n))}`;
const log = (uid: string): string => `lists/${LIST}/history/${uid}`;
const cid = (n: number): string => `${String(n).padStart(8, "0")}${"x".repeat(12)}`;
const entryId = (uid: string, n: number): string => `${log(uid)}/changes/${cid(n)}`;
const entry = (after: Fields | null, more: Fields = {}, n = 1): Fields => ({
    ...{ item: h.itemId(String(n)), before: { name: "Milk" }, after, at: NOW, base: null, ...more },
});
const PLAIN: Fields = {
    ...{ kind: "PLAIN", name: "List", createdBy: ALICE, sharedWith: HOME, schemaVersion: 1 },
    ...{ createdAt: at(0), updatedAt: at(0), itemCount: 1, haveCount: 0 },
};
const list = (more: Fields = {}): Fields => ({ ...PLAIN, historyFrom: at(0), ...more });
const by = (uid: string, fields: Fields): Fields => ({ ...fields, updatedAt: NOW, updatedBy: uid });
// Each log holds entries 1 to 4: long before the share, 1 ms before it, at it and 1 ms after it.
const TIMES = [-1000, -1, 0, 1];
const logOf = (uid: string): Record<string, Fields> => ({
    [log(uid)]: { since: at(-1000) },
    ...Object.fromEntries(TIMES.map((t, i) => [entryId(uid, i + 1), entry({}, { at: at(t) })])),
});

async function seed(docs: Record<string, Fields>): Promise<void> {
    await env.withSecurityRulesDisabled(async (admin) => {
        const batch = admin.firestore().batch();
        for (const [p, data] of Object.entries(docs)) batch.set(admin.firestore().doc(p), data);
        await batch.commit();
    });
}
// The data of one document, or undefined, as the list's creator reads it.
const stored = async (p: string): Promise<unknown> => (await alice.verified.doc(p).get()).data();
const changes = (db: h.Db, uid: string): Query => db.collection(`${log(uid)}/changes`);
const inOrder = (db: h.Db, uid: string): Query => changes(db, uid).orderBy("at");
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
// A rename of item 1 with its entry `n`, in the log of `owner`.
const rename = (db: h.Db, uid: string, n: number, name: string, more: Fields = {}, owner = uid) =>
    commit(db, [
        [item(1), by(uid, { name })],
        [entryId(owner, n), entry({ name }, more), "set"],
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
    await env.clearFirestore();
    await seed({
        [`households/${HOME}`]: { name: "Home", createdBy: BOB, ownerUid: BOB, deleted: false },
        [`households/${HOME}/members/${ALICE}`]: { role: "member" },
        [`households/${HOME}/members/${BOB}`]: { role: "owner" },
        [`households/${HOME}/members/carol`]: { role: "member" },
        [`lists/${LIST}`]: list(),
        [item(1)]: {
            ...ADD,
            ...{ name: "Milk", createdBy: ALICE, updatedAt: at(0), updatedBy: ALICE },
        },
        ...logOf(ALICE),
        ...logOf(BOB),
        ...logOf(RITA),
    });
});

test("every allow statement of the block requires signedIn()", () => {
    expect(h.withoutSignedIn(RULES)).toEqual([]);
    expect(h.withoutSignedIn(TRY)).toEqual([]);
});

describe("reading a log", () => {
    test("verified only: my own, newest first, also what is older than the share", async () => {
        const mine = (db: h.Db): Query => changes(db, BOB).orderBy("at", "desc");
        await h.verifiedOnly(bob, (db) => mine(db).get());
        expect(numbers(await mine(bob.verified).get())).toEqual([4, 3, 2, 1]);
    });

    // Every shape M3-16 needs: from the share on, a window, newest first with a limit (the next page is below).
    const from = (q: Query, ms = 0): Query => q.where("at", ">=", at(ms));
    const newest = (q: Query): Query => from(q).orderBy("at", "desc");
    test.each<[string, number[], (q: Query) => Query]>([
        ["from historyFrom on", [3, 4], (q) => from(q)],
        ["later than historyFrom", [4], (q) => q.where("at", ">", at(0))],
        ["a window", [3], (q) => from(q).where("at", "<", at(1))],
        ["newest first, limited", [4], (q) => newest(q).limit(1)],
    ])("verified only: a member, another's or a former member's log, %s", async (_, ids, shape) => {
        for (const uid of [ALICE, RITA]) {
            await h.verifiedOnly(carol, (db) => shape(changes(db, uid)).get());
            expect(numbers(await shape(changes(carol.verified, uid)).get())).toEqual(ids);
        }
    });

    test.each<[string, (q: Query) => Query]>([
        ["no start", (q) => q],
        ["newest first without a start", (q) => q.orderBy("at", "desc").limit(1)],
        ["a start 1 ms before historyFrom", (q) => from(q, -1)],
        ["a cursor as its only start", (q) => q.orderBy("at").startAt(at(0))],
        ["only an end", (q) => q.where("at", "<=", at(1))],
    ])("denied: a member's query of another's log with %s", async (_, shape) => {
        for (const uid of [ALICE, RITA])
            await assertFails(shape(changes(carol.verified, uid)).get());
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
        await h.verifiedOnly(alice, (db) => changes(db, BOB).get());
    });

    test("denied: a stranger, and another member on a list without historyFrom", async () => {
        await assertFails(from(changes(eve.verified, ALICE)).get());
        await assertFails(changes(eve.verified, "eve").get());
        await seed({ [`lists/${LIST}`]: PLAIN });
        await assertFails(from(changes(carol.verified, ALICE)).get());
        await assertSucceeds(changes(carol.verified, "carol").get());
    });

    test("the logs of a list are found by a member, not by a stranger", async () => {
        await h.verifiedOnly(carol, (db) => db.collection(`lists/${LIST}/history`).get());
        await assertFails(eve.verified.collection(`lists/${LIST}/history`).get());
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
        const alone = (n: number): Write => [entryId(BOB, n), entry({ name: "Milk" }), "set"];
        for (const state of [list({ deleting: true }), PLAIN]) {
            await seed({ [`lists/${LIST}`]: state });
            await assertFails(commit(bob.verified, [alone(5)]));
            await assertFails(carol.verified.doc(log("carol")).set({ since: NOW }));
        }
        await seed({ [`lists/${LIST}`]: list(), [log("eve")]: { since: at(0) } });
        await assertFails(eve.verified.doc(entryId("eve", 5)).set(entry({ name: "Milk" })));
        await assertSucceeds(commit(bob.verified, [alone(5)]));
    });

    test("denied: no log document yet, another's, a stranger's, a second one, a changed entry", async () => {
        const since = { since: NOW };
        await assertFails(rename(carol.verified, "carol", 5, "Oat milk"));
        await assertFails(carol.verified.doc(log("dan")).set(since));
        await assertFails(carol.verified.doc(log("carol")).set({ since: at(9) }));
        await h.verifiedOnly(carol, (db) => db.doc(log("carol")).set(since));
        await assertSucceeds(rename(carol.verified, "carol", 5, "Oat milk"));
        await assertFails(carol.verified.doc(log("carol")).set(since));
        await assertFails(eve.verified.doc(log("eve")).set(since));
        await assertFails(bob.verified.doc(entryId(BOB, 3)).update({ at: NOW }));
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
    test("50 changes made offline arrive in the order they were made", async () => {
        const db = bob.verified;
        await db.disableNetwork();
        const queued = Array.from({ length: 50 }, (_, i) =>
            rename(db, BOB, i + 5, `n${String(i)}`),
        );
        await db.enableNetwork();
        await Promise.all(queued);
        const result = await inOrder(bob.verified, BOB).get({ source: "server" });
        expect(numbers(result)).toEqual(Array.from({ length: 54 }, (_, i) => i + 1));
        expect(result.docs.slice(4).map((d): unknown => d.get("after.name"))).toEqual(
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
        expect(numbers(cached)).toEqual([1, 2, 3, 4, 5, 6, 7, 8]);
        expect(cached.docs.map((d) => d.metadata.hasPendingWrites).indexOf(true)).toBe(5);
        await db.enableNetwork();
        await Promise.all(queued);
    });
});

describe("deleting", () => {
    test("verified only: 100 own entries in one batch, on the path alone (the list is gone)", async () => {
        const ids = Array.from({ length: 100 }, (_, i) => entryId(BOB, i + 1));
        await seed(Object.fromEntries(ids.map((id) => [id, entry({}, { at: at(-1) })])));
        await env.withSecurityRulesDisabled((a) => a.firestore().doc(`lists/${LIST}`).delete());
        await h.verifiedOnly(bob, (db) => commit(db, ids.map(gone)));
        await assertSucceeds(bob.verified.doc(log(BOB)).delete());
    });

    test("a former member's log: a member from historyFrom on, the creator all of it", async () => {
        const db = carol.verified;
        await assertFails(db.doc(entryId(RITA, 2)).delete());
        const newer = [entryId(RITA, 3), entryId(RITA, 4)];
        await h.verifiedOnly(carol, (d) => commit(d, newer.map(gone)));
        await assertFails(db.doc(log(RITA)).delete());
        const older = [entryId(RITA, 1), entryId(RITA, 2), log(RITA)];
        await h.verifiedOnly(alice, (d) => commit(d, older.map(gone)));
    });

    test("denied: a current member's log and the creator's, also after stop sharing; a stranger", async () => {
        await assertFails(alice.verified.doc(entryId(BOB, 4)).delete());
        await assertFails(carol.verified.doc(entryId(BOB, 4)).delete());
        await assertFails(carol.verified.doc(entryId(ALICE, 4)).delete());
        await assertFails(eve.verified.doc(entryId(RITA, 4)).delete());
        await seed({ [`lists/${LIST}`]: list({ sharedWith: null }) });
        await assertFails(carol.verified.doc(entryId(RITA, 4)).delete());
        await assertSucceeds(alice.verified.doc(entryId(BOB, 4)).delete());
    });
});

// trace: M3-06.1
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
            expect(results.length).toBe(8);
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
            "own entries cannot be deleted",
            "allow delete: if signedIn() && clears(lid, uid, resource.data.at);",
            "",
            ["my own 21 entries deleted in one batch, their list gone"],
        ],
        [
            "a delete of an own entry reads the list",
            "allow delete: if signedIn() && clears(lid, uid, resource.data.at);",
            "allow delete: if signedIn() && get(listDoc(lid)).data.createdBy == uid;",
            ["my own 21 entries deleted in one batch, their list gone"],
        ],
        [
            "my own log is refused",
            "(uid == request.auth.uid || seesFrom(list, resource.data.at))",
            "uid != request.auth.uid && seesFrom(list, resource.data.at)",
            [
                "my own log, newest first",
                "another log, a window with both ends",
                "my own 21 entries deleted in one batch, their list gone",
            ],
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
