import {
    assertFails,
    assertSucceeds,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";

// M3-08 (PLAN 3.1, the History rows; M3.md H7, H8, H10, H13): the people of Update list start a list's
// history, once, and each makes logs of their own, whose document holds their uid and the request time.
// They find a list's logs by a query from its createdAt on, and anyone their own by uid. Closing a log is
// M3-09's, its entries M3-08.1's. Each test seeds its world with rules off.
// trace: M3-08
type Fields = Record<string, unknown>;
type Query = firebase.firestore.Query;
type Request = (db: h.Db) => Promise<unknown>;
let env: RulesTestEnvironment;
const clients = new Map<string, Record<h.Client, h.Db>>();
const c = (uid: string): Record<h.Client, h.Db> => {
    const found = clients.get(uid) ?? h.connect(env, uid);
    clients.set(uid, found);
    return found;
};

// Bob owns HOME, alice and carol are members; rita was removed, eve is a stranger. Dan is a tombstone
// member: his member doc is still in TOMB, tom's household. LONG has a uid as Firebase Auth makes them.
const [ALICE, BOB, CAROL, RITA, EVE] = [h.UID, "bob", "carol", "rita", "eve"];
const [DAN, TOM, LONG] = ["dan", "tom", "Uid4567890123456789012345678"];
const [HOME, TOMB] = ["household00000000001", "household00000000002"];
const MADE = Date.UTC(2026, 0, 2); // the lists' createdAt
const at = (ms: number): firebase.firestore.Timestamp =>
    firebase.firestore.Timestamp.fromMillis(MADE + ms);
const NOW = firebase.firestore.FieldValue.serverTimestamp();
const plain = (createdBy: string, sharedWith: string | null): Fields => ({
    ...{ kind: "PLAIN", name: "List", createdBy, sharedWith, schemaVersion: 1 },
    ...{ createdAt: at(0), updatedAt: at(0), itemCount: 2, haveCount: 0 },
});
const LISTS: Record<string, Fields> = {
    private: plain(ALICE, null),
    shared: plain(ALICE, HOME),
    toms: plain(TOM, TOMB), // not yet unshared after the soft delete
};
const listDoc = (lid: string): string => `lists/${lid}`;
const id = (name: string): string => name.padEnd(20, "0");
const logDoc = (lid: string, log: string): string => `lists/${lid}/history/${log}`;
// The stored logs of a list: alice's from the moment it was made, a closed one, rita's still open and one of
// bob's, the only one that is not from before historyFrom.
const LOGS: Record<string, Fields> = {
    [id("alice")]: { uid: ALICE, since: at(0) },
    [id("closed")]: { uid: null, since: at(1), until: at(4) },
    [id("rita")]: { uid: RITA, since: at(2) },
    [id("bob")]: { uid: BOB, since: at(5) },
};

async function seed(docs: Record<string, Fields>): Promise<void> {
    await env.withSecurityRulesDisabled(async (admin) => {
        for (const [p, data] of Object.entries(docs)) await admin.firestore().doc(p).set(data);
    });
}
// Each list, with a history unless `more` replaces it.
async function seedLists(more: Fields = { historyFrom: at(3) }): Promise<void> {
    for (const [lid, l] of Object.entries(LISTS)) await seed({ [listDoc(lid)]: { ...l, ...more } });
}

beforeAll(async () => {
    env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules: h.RULES } });
}, h.SETUP_TIMEOUT);
afterAll(async () => {
    await env.cleanup();
});
beforeEach(async () => {
    await env.clearFirestore();
    const membership = { role: "member", displayName: "Name", joinedAt: at(0) };
    await seed({
        [`households/${HOME}`]: { name: "Home", ownerUid: BOB, deleted: false },
        [`households/${TOMB}`]: { name: "", ownerUid: TOM, deleted: true },
        ...Object.fromEntries(
            [ALICE, BOB, CAROL, LONG].map((u) => [`households/${HOME}/members/${u}`, membership]),
        ),
        [`households/${TOMB}/members/${DAN}`]: membership,
    });
});

// The people of Update list; everyone else fails the caller check alone.
const PEOPLE: [string, string, string][] = [
    ["the creator of a private list", ALICE, "private"],
    ["the creator of a shared list", ALICE, "shared"],
    ["a plain member", CAROL, "shared"],
    ["the household's owner", BOB, "shared"],
];
const OTHERS: [string, string, string][] = [
    ["a stranger", EVE, "shared"],
    ["a removed member", RITA, "shared"],
    ["a member of the creator's household, on a private list", CAROL, "private"],
];
// Each denied to dan, a tombstone member; allowed once his household is live, so only LIVE denies it.
async function onlyWhileLive(...requests: Request[]): Promise<void> {
    for (const request of requests) await assertFails(request(c(DAN).verified));
    await seed({ [`households/${TOMB}`]: { name: "Home", ownerUid: TOM, deleted: false } });
    for (const request of requests) await h.verifiedOnly(c(DAN), request);
}

describe("starting a list's history", () => {
    const START: Fields = { historyFrom: NOW, updatedAt: NOW };
    const start =
        (lid: string, data = START): Request =>
        (db) =>
            db.doc(listDoc(lid)).update(data);
    beforeEach(() => seedLists({}));

    test.each(PEOPLE)("verified only: by %s; a second start is denied", async (_, uid, lid) => {
        await h.verifiedOnly(c(uid), start(lid));
        await assertFails(start(lid)(c(uid).verified));
    });

    test.each<[string, Fields]>([
        ["a historyFrom of the phone's own", { historyFrom: at(9) }],
        ["a historyFrom of null", { historyFrom: null }],
        ["no updatedAt", { updatedAt: at(0) }],
        ["an updatedAt of the phone's own", { updatedAt: at(9) }],
        ["a rename", { name: "Food" }],
        ["a stop-share", { sharedWith: null }],
        ["a count", { itemCount: 3 }],
        ["the deleting flag", { deleting: true }],
        ["historyPrivate", { historyPrivate: true }],
        ["historyCleared", { historyCleared: true }],
        ["an unknown key", { color: "red" }],
        ["createdAt", { createdAt: NOW }],
        ["another creator", { createdBy: CAROL }],
        ["another kind", { kind: "COLLECTION" }],
        ["a sort", { sort: "HAND" }],
        ["another schemaVersion", { schemaVersion: 2 }],
    ])("denied: a start with %s", async (_, wrong) => {
        await assertFails(start("shared", { ...START, ...wrong })(c(ALICE).verified));
        await assertSucceeds(start("shared")(c(ALICE).verified));
    });

    test("denied: historyFrom taken out again, and a start while the list is deleting", async () => {
        await seedLists();
        const out = { ...START, historyFrom: firebase.firestore.FieldValue.delete() };
        await assertFails(start("shared", out)(c(ALICE).verified));
        await seedLists({ deleting: true });
        for (const uid of [ALICE, CAROL]) await assertFails(start("shared")(c(uid).verified));
    });

    test.each(OTHERS)("denied: by %s", async (_, uid, lid) => {
        await assertFails(start(lid)(c(uid).verified));
    });

    test("denied: by a tombstone member", () => onlyWhileLive(start("toms")));
});

describe("making a log", () => {
    const mine = (uid: string): Fields => ({ uid, since: NOW });
    const make =
        (uid: string, lid = "shared", log = id("new"), data = mine(uid)): Request =>
        (db) =>
            db.doc(logDoc(lid, log)).set(data);
    beforeEach(() => seedLists());

    test.each(PEOPLE)("verified only: by %s, a second one too", async (_, uid, lid) => {
        await h.verifiedOnly(c(uid), make(uid, lid));
        await assertSucceeds(make(uid, lid, id("second"))(c(uid).verified));
    });

    test.each<[string, Fields]>([
        ["another's uid", { uid: BOB, since: NOW }],
        ["a uid of null", { uid: null, since: NOW }],
        ["no uid", { since: NOW }],
        ["an earlier since", { uid: CAROL, since: at(0) }],
        ["a later since", { uid: CAROL, since: firebase.firestore.Timestamp.fromMillis(4e12) }],
        ["no since", { uid: CAROL }],
        ["an until", { ...mine(CAROL), until: NOW }],
        ["another key", { ...mine(CAROL), name: "Carol" }],
    ])("denied: a log with %s", async (_, data) => {
        await assertFails(make(CAROL, "shared", id("new"), data)(c(CAROL).verified));
    });

    test("denied: an id of 19 or 21 characters or with a _, or the account id", async () => {
        const good = LONG.slice(0, 20);
        for (const wrong of [good.slice(1), `${good}x`, `${good.slice(1)}_`, LONG])
            await assertFails(make(LONG, "shared", wrong)(c(LONG).verified));
        await assertSucceeds(make(LONG, "shared", good)(c(LONG).verified));
    });

    test.each<[string, Fields]>([
        ["without historyFrom", {}],
        ["that is deleting", { historyFrom: at(3), deleting: true }],
    ])("denied: on a list %s", async (_, more) => {
        await seedLists(more);
        for (const uid of [ALICE, CAROL]) await assertFails(make(uid)(c(uid).verified));
    });

    test.each(OTHERS)("denied: by %s", async (_, uid, lid) => {
        await assertFails(make(uid, lid)(c(uid).verified));
    });

    test("denied: by a tombstone member", () => onlyWhileLive(make(DAN, "toms")));

    test("denied: any change of a log but its closing, also of my own, and its delete", async () => {
        await seed({ [logDoc("shared", id("bob"))]: { uid: BOB, since: at(5) } });
        for (const uid of [ALICE, BOB, CAROL]) {
            const doc = c(uid).verified.doc(logDoc("shared", id("bob")));
            const wrong = [{ since: NOW }, { uid }, { uid: null }, { until: NOW }, { name: "B" }];
            for (const data of wrong) await assertFails(doc.update(data));
            await assertFails(doc.set(mine(uid)));
            await assertFails(doc.delete());
        }
    });
});

describe("finding logs", () => {
    const logs = (db: h.Db, lid = "shared"): Query => db.collection(`${listDoc(lid)}/history`);
    const from = (q: Query, ms = 0): Query => q.where("since", ">=", at(ms));
    const own = (q: Query, uid: string): Query => q.where("uid", "==", uid);
    const found = async (q: Query): Promise<string[]> => (await q.get()).docs.map((d) => d.id);
    beforeEach(async () => {
        await seedLists();
        for (const lid of Object.keys(LISTS))
            for (const [log, data] of Object.entries(LOGS))
                await seed({ [logDoc(lid, log)]: data });
    });

    // Also the logs from before historyFrom and a closed one.
    test.each(PEOPLE)("verified only: all from createdAt on, by %s", async (_, uid, lid) => {
        await h.verifiedOnly(c(uid), (db) => from(logs(db, lid)).get());
        expect(await found(from(logs(c(uid).verified, lid)))).toEqual(Object.keys(LOGS));
        await h.verifiedOnly(c(uid), (db) => db.doc(logDoc(lid, id("closed"))).get());
        await seedLists({ historyFrom: at(3), deleting: true }); // the delete pass finds them too (H11)
        await assertSucceeds(from(logs(c(uid).verified, lid)).get());
    });

    test.each<[string, (q: Query) => Query]>([
        ["no start", (q) => q],
        ["a start 1 ms before createdAt", (q) => from(q, -1)],
        ["a cursor as its only start", (q) => q.orderBy("since").startAt(at(0))],
        ["only an end", (q) => q.where("since", "<=", at(9))],
        ["another's uid and no start", (q) => own(q, RITA)],
    ])("denied: the creator's and a member's query with %s", async (_, shape) => {
        for (const uid of [ALICE, CAROL]) await assertFails(shape(logs(c(uid).verified)).get());
    });

    test("verified only: my own by uid, without a start, also when I left or the list is gone", async () => {
        const mine = (db: h.Db): Query => own(logs(db), RITA);
        await h.verifiedOnly(c(RITA), (db) => mine(db).get());
        await env.withSecurityRulesDisabled((a) => a.firestore().doc(listDoc("shared")).delete());
        await h.verifiedOnly(c(RITA), (db) => mine(db).get());
        expect(await found(mine(c(RITA).verified))).toEqual([id("rita")]);
        await h.verifiedOnly(c(RITA), (db) => db.doc(logDoc("shared", id("rita"))).get());
    });

    test.each(OTHERS)("denied: all, another's by uid, or one, by %s", async (_, uid, lid) => {
        const db = c(uid).verified;
        await assertFails(from(logs(db, lid)).get());
        await assertFails(from(own(logs(db, lid), ALICE)).get());
        await assertFails(db.doc(logDoc(lid, id("alice"))).get());
    });

    test("denied: the same, by a tombstone member", () =>
        onlyWhileLive(
            (db) => from(logs(db, "toms")).get(),
            (db) => from(own(logs(db, "toms"), ALICE)).get(),
            (db) => db.doc(logDoc("toms", id("alice"))).get(),
        ));

    // Someone who knew the id of a deleted list makes it again (P3): its createdAt is new.
    test("denied: another's log left behind, on a list made again under the id of a deleted one", async () => {
        await seed({
            [listDoc("shared")]: { ...LISTS.shared, createdAt: at(6), historyFrom: at(7) },
        });
        for (const uid of [ALICE, CAROL]) {
            const db = c(uid).verified;
            await assertFails(from(logs(db), 5).get());
            await assertFails(from(own(logs(db), BOB)).get());
            await assertFails(db.doc(logDoc("shared", id("bob"))).get());
            expect(await found(from(logs(db), 6))).toEqual([]);
        }
        expect(await found(own(logs(c(ALICE).verified), ALICE))).toEqual([id("alice")]); // her own open one
    });
});
