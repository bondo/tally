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
// They find a list's logs by a query from its createdAt on, and anyone their own by uid. M3-08.1 (H10): they
// read the entries of a log. M3-08.1.1 (H7 to H9, H18): each writes entries into their own, with the change;
// M3-08.1.1.1 (H2, H5): that of an Undo or Redo names the step before it. M3-08.1.2 (H5): the step of an Undo of a
// late one. M3-19 (H12): one of the list's name. M3-25.1 (H12, M2.md K16): one of a move in My order.
// M3-09 (H9, H10): a share of a list with a history starts what a member reads anew, and a log is closed when
// its writer goes. M3-09.1 (H11, H13): entries and logs are deleted with their list. Each test seeds its world
// with rules off.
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
        const batch = admin.firestore().batch();
        for (const [p, data] of Object.entries(docs)) batch.set(admin.firestore().doc(p), data);
        await batch.commit();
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

// trace: M3-08.1 ITEM-06.6
// trace: M3-06.1
describe("reading the entries of a log", () => {
    // Entries 1 to 4 of each log: at the list's createdAt, 1 ms before historyFrom, at it and 1 ms later.
    const TIMES = [0, 2, 3, 4];
    const cid = (n: number): string => `${String(n).padStart(8, "0")}${"x".repeat(12)}`;
    const entryDoc = (lid: string, log: string, n: number): string =>
        `${logDoc(lid, id(log))}/changes/${cid(n)}`;
    const entries = (db: h.Db, log: string, lid = "shared"): Query =>
        db.collection(`${logDoc(lid, id(log))}/changes`);
    const from = (q: Query, ms: number): Query => q.where("at", ">=", at(ms));
    const newest = (q: Query): Query => q.orderBy("at", "desc");
    const read = async (q: Query): Promise<number[]> =>
        (await q.get()).docs.map((d) => Number(d.id.slice(0, 8)));
    const NAMES = ["alice", "closed", "rita", "bob"];
    const remove = (...paths: string[]): Promise<void> =>
        env.withSecurityRulesDisabled(async (admin) => {
            for (const p of paths) await admin.firestore().doc(p).delete();
        });
    beforeEach(async () => {
        await seedLists();
        for (const lid of Object.keys(LISTS)) {
            for (const [log, data] of Object.entries(LOGS))
                await seed({ [logDoc(lid, log)]: data });
            for (const log of NAMES)
                for (const [i, ms] of TIMES.entries())
                    await seed({
                        [entryDoc(lid, log, i + 1)]: { item: id("item"), at: at(ms) },
                    });
        }
    });

    // On the log's document alone: rita was removed, and then the list is gone too.
    test("verified only: my own open log whole, newest first, without a range; not once closed", async () => {
        const mine = (db: h.Db): Query => newest(entries(db, "rita"));
        await h.verifiedOnly(c(RITA), (db) => mine(db).get());
        await h.verifiedOnly(c(RITA), (db) => db.doc(entryDoc("shared", "rita", 1)).get());
        await remove(listDoc("shared"));
        expect(await read(mine(c(RITA).verified))).toEqual([4, 3, 2, 1]);
        await seedLists();
        const closed = { uid: null, since: at(2), until: at(9) };
        await seed({
            [logDoc("shared", id("rita"))]: closed,
            [logDoc("shared", id("bob"))]: closed,
        });
        await assertFails(mine(c(RITA).verified).get());
        await assertFails(from(mine(c(RITA).verified), 3).get());
        await assertFails(newest(entries(c(BOB).verified, "bob")).get()); // a member's: as any other log
        await assertSucceeds(from(entries(c(BOB).verified, "bob"), 3).get());
    });

    test.each<[string, number[], (q: Query) => Query]>([
        ["from historyFrom on", [3, 4], (q) => from(q, 3)],
        ["later than historyFrom", [4], (q) => q.where("at", ">", at(3))],
        ["a window", [3], (q) => from(q, 3).where("at", "<", at(4))],
        ["newest first, a page", [4], (q) => newest(from(q, 3)).limit(1)],
    ])("verified only: a member, any other log, %s", async (_, want, shape) => {
        for (const log of ["alice", "closed", "rita"]) {
            await h.verifiedOnly(c(BOB), (db) => shape(entries(db, log)).get());
            expect(await read(shape(entries(c(BOB).verified, log)))).toEqual(want);
        }
    });

    test("a member's next page, after the last document; one entry from historyFrom on", async () => {
        const db = c(CAROL).verified;
        const page = await newest(from(entries(db, "closed"), 3))
            .limit(1)
            .get();
        expect(await read(page.query.startAfter(page.docs[0]))).toEqual([3]);
        await h.verifiedOnly(c(CAROL), (d) => d.doc(entryDoc("shared", "bob", 3)).get());
        await assertFails(db.doc(entryDoc("shared", "bob", 2)).get());
    });

    test.each<[string, (q: Query) => Query]>([
        ["no start", (q) => q],
        ["newest first without a start", (q) => newest(q).limit(1)],
        ["a start 1 ms before historyFrom", (q) => from(q, 2)],
        ["a cursor as its only start", (q) => q.orderBy("at").startAt(at(3))],
        ["only an end", (q) => q.where("at", "<=", at(4))],
    ])("denied: a member's query of another log with %s", async (_, shape) => {
        for (const log of ["alice", "closed", "rita", "bob"])
            await assertFails(shape(entries(c(CAROL).verified, log)).get());
    });

    // Alice made both lists. The other logs hold entries from before the share, which only she reads.
    test.each(["private", "shared"])(
        "verified only: the creator, any log of the %s list from createdAt on",
        async (lid) => {
            for (const log of ["closed", "rita", "bob"]) {
                await h.verifiedOnly(c(ALICE), (db) => from(entries(db, log, lid), 0).get());
                const other = entries(c(ALICE).verified, log, lid);
                expect(await read(newest(from(other, 0)))).toEqual([4, 3, 2, 1]);
                await assertSucceeds(
                    c(ALICE)
                        .verified.doc(entryDoc(lid, log, 1))
                        .get(),
                );
                await assertFails(other.get());
                await assertFails(from(other, -1).get());
                await assertFails(other.orderBy("at").startAt(at(0)).get());
            }
        },
    );

    test("the delete pass reads the entries of a deleting list too (H11): the creator, a member", async () => {
        await seedLists({ historyFrom: at(3), deleting: true });
        for (const log of ["closed", "rita", "bob"]) {
            expect(await read(from(entries(c(ALICE).verified, log), 0))).toEqual([1, 2, 3, 4]);
            expect(await read(from(entries(c(CAROL).verified, log), 3))).toEqual([3, 4]);
        }
    });

    test("denied: a member, on a list without historyFrom; my own open log still", async () => {
        await seedLists({});
        await assertFails(from(entries(c(CAROL).verified, "alice"), 3).get());
        await assertFails(
            c(CAROL)
                .verified.doc(entryDoc("shared", "alice", 4))
                .get(),
        );
        await assertSucceeds(entries(c(BOB).verified, "bob").get());
    });

    test.each(OTHERS)("denied: another log, or one entry of it, by %s", async (_, uid, lid) => {
        for (const log of ["alice", "closed", "bob"]) {
            await assertFails(from(entries(c(uid).verified, log, lid), 3).get());
            await assertFails(
                c(uid)
                    .verified.doc(entryDoc(lid, log, 4))
                    .get(),
            );
        }
    });

    test("denied: another log, by a tombstone member", () =>
        onlyWhileLive(
            (db) => from(entries(db, "alice", "toms"), 3).get(),
            (db) => db.doc(entryDoc("toms", "closed", 4)).get(),
        ));

    // As the logs above: the list is made again under its id, at 6 ms, later than every entry left behind.
    test.each(["with", "without"])(
        "denied: any entry left behind on a list made again under the id of a deleted one, %s its log",
        async (left) => {
            const again = { ...LISTS.shared, createdAt: at(6), historyFrom: at(7) };
            await seed({ [listDoc("shared")]: again });
            const logs = ["closed", "rita", "bob"];
            if (left === "without") await remove(...logs.map((l) => logDoc("shared", id(l))));
            for (const [uid, start] of [
                [ALICE, 6],
                [CAROL, 7],
            ] as const)
                for (const log of logs) {
                    const other = entries(c(uid).verified, log);
                    await assertFails(from(other, start - 1).get());
                    await assertFails(
                        c(uid)
                            .verified.doc(entryDoc("shared", log, 4))
                            .get(),
                    );
                    expect(await read(from(other, start))).toEqual([]);
                }
        },
    );

    // The limit of the test above, accepted (M3-09.1, S1-01 on #1656; PLAN 3.1 says why): a log deleted before its
    // entries, which only a modified app does.
    test("accepted: whoever makes a log again under its id reads the entries left behind in it", async () => {
        await seed({
            [listDoc("shared")]: { ...LISTS.shared, createdAt: at(6), historyFrom: at(7) },
        });
        await remove(logDoc("shared", id("bob")));
        const left = entries(c(CAROL).verified, "bob");
        await assertFails(left.get());
        await assertSucceeds(
            c(CAROL)
                .verified.doc(logDoc("shared", id("bob")))
                .set({ uid: CAROL, since: NOW }),
        );
        expect(await read(left)).toEqual([1, 2, 3, 4]);
    });

    test("denied: any change of an entry, or its delete while the list stays, also of my own", async () => {
        for (const uid of [ALICE, BOB]) {
            const doc = c(uid).verified.doc(entryDoc("shared", "bob", 4));
            await assertSucceeds(doc.get());
            for (const data of [{ at: NOW }, { before: { name: "Milk" } }, { uid }])
                await assertFails(doc.update(data));
            await assertFails(doc.delete());
        }
    });
});

// trace: M3-09 ITEM-06.6
describe("sharing a list with a history", () => {
    const SHARE: Fields = { sharedWith: HOME, updatedAt: NOW };
    const AGAIN: Fields = { ...SHARE, historyFrom: NOW, historyPrivate: true };
    const AWAY = "household00000000003"; // eve's
    const update =
        (data: Fields, lid = "private"): Request =>
        (db) =>
            db.doc(listDoc(lid)).update(data);
    beforeEach(async () => {
        await seedLists();
        await seed({
            [`households/${AWAY}`]: { name: "Away", ownerUid: EVE, deleted: false },
            [`households/${AWAY}/members/${EVE}`]: { role: "owner", joinedAt: at(0) },
        });
    });

    test("verified only: by its creator, again after a stop, which keeps both; a member reads from then on", async () => {
        const entry = (log: string): string => `${logDoc("private", log)}/changes/${id("one")}`;
        for (const [log, data] of Object.entries(LOGS))
            await seed({ [logDoc("private", log)]: data, [entry(log)]: { at: at(9) } });
        const stored = async (): Promise<Fields | undefined> =>
            (await c(ALICE).verified.doc(listDoc("private")).get()).data();
        await h.verifiedOnly(c(ALICE), update(AGAIN));
        const first = await stored();
        expect(first).toMatchObject({ sharedWith: HOME, historyPrivate: true });
        for (const log of Object.keys(LOGS))
            await assertFails(c(CAROL).verified.doc(entry(log)).get());
        await assertSucceeds(
            c(ALICE)
                .verified.doc(entry(id("rita")))
                .get(),
        );
        const changes = c(CAROL).verified.collection(`${logDoc("private", id("alice"))}/changes`);
        await assertSucceeds(changes.where("at", ">=", first?.historyFrom).get());
        await h.verifiedOnly(c(ALICE), update({ ...SHARE, sharedWith: null }));
        expect(await stored()).toMatchObject({
            ...{ sharedWith: null, historyFrom: first?.historyFrom, historyPrivate: true },
        });
        await assertFails(update(SHARE)(c(ALICE).verified));
        await assertSucceeds(update({ ...SHARE, historyFrom: NOW })(c(ALICE).verified)); // private already
        expect((await stored())?.historyFrom).not.toEqual(first?.historyFrom);
        await assertFails(changes.where("at", ">=", first?.historyFrom).get()); // hidden by the new share
    });

    // Each differs from the allowed share in one thing.
    test.each<[string, Fields, Fields?]>([
        ["neither key, as an older version's", SHARE],
        ["historyFrom as it was", { ...SHARE, historyPrivate: true }],
        ["a historyFrom of the phone's own", { ...AGAIN, historyFrom: at(9) }],
        [
            "historyFrom taken out",
            { ...AGAIN, historyFrom: firebase.firestore.FieldValue.delete() },
        ],
        ["no historyPrivate", { ...SHARE, historyFrom: NOW }],
        ["a historyPrivate of false", { ...AGAIN, historyPrivate: false }],
        ["no updatedAt", { ...AGAIN, updatedAt: at(0) }],
        ["a rename", { ...AGAIN, name: "Food" }],
        ["historyCleared", { ...AGAIN, historyCleared: true }],
        ["a household she is no member of", { ...AGAIN, sharedWith: AWAY }],
        ["nobody", { ...AGAIN, sharedWith: null }],
        ["another household than now", AGAIN, { sharedWith: AWAY }],
        ["nobody, once shared", { ...AGAIN, sharedWith: null }, { sharedWith: HOME }],
        ["the same household again", AGAIN, { sharedWith: HOME }],
    ])("denied: a share with %s", async (_, data, stored = {}) => {
        await seedLists({ historyFrom: at(3), ...stored });
        await assertFails(update(data)(c(ALICE).verified));
        await seedLists();
        await assertSucceeds(update(AGAIN)(c(ALICE).verified));
    });

    test("denied: by a member who did not make it, and by its creator who left the household", async () => {
        await assertFails(update(AGAIN)(c(CAROL).verified));
        await seedLists({ historyFrom: at(3), createdBy: RITA });
        await assertFails(update(AGAIN)(c(RITA).verified));
    });

    test("denied: with a tombstone, by a member whose document is still there", async () => {
        await seedLists({ historyFrom: at(3), createdBy: DAN, sharedWith: null });
        await onlyWhileLive(update({ ...AGAIN, sharedWith: TOMB }, "toms"));
    });

    // H13: as today, by any version.
    test("a list without a history is shared without the new keys, never with them", async () => {
        await seedLists({});
        await assertFails(update(AGAIN)(c(ALICE).verified));
        await assertFails(update({ ...SHARE, historyPrivate: true })(c(ALICE).verified));
        await h.verifiedOnly(c(ALICE), update(SHARE));
    });
});

// trace: M3-09 ITEM-06.12
describe("closing a log", () => {
    const CLOSE: Fields = { uid: null, until: NOW };
    const close =
        (log: string, lid = "shared", data = CLOSE): Request =>
        (db) =>
            db.doc(logDoc(lid, id(log))).update(data);
    const reopen = (...names: string[]): Promise<void> =>
        seed(
            Object.fromEntries(
                ["private", "shared"].flatMap((lid) =>
                    names.map((n) => [logDoc(lid, id(n)), LOGS[id(n)] ?? {}]),
                ),
            ),
        );
    const gone = (path: string): Promise<void> =>
        env.withSecurityRulesDisabled((admin) => admin.firestore().doc(path).delete());
    beforeEach(async () => {
        await seedLists();
        await reopen("alice", "closed", "rita", "bob");
    });

    test("verified only: my own on its document alone, also when I left or the list is gone", async () => {
        await h.verifiedOnly(c(ALICE), close("alice"));
        await h.verifiedOnly(c(BOB), close("bob"));
        const mine = c(RITA).verified.doc(logDoc("shared", id("rita")));
        await h.verifiedOnly(c(RITA), close("rita"));
        await assertFails(mine.get()); // not hers any more
        const closed = await c(ALICE).verified.doc(mine.path).get();
        expect(closed.data()).toMatchObject({ uid: null, since: at(2) });
        expect(Object.keys(closed.data() ?? {}).sort()).toEqual(["since", "uid", "until"]);
        await reopen("rita");
        await gone(listDoc("shared"));
        await h.verifiedOnly(c(RITA), close("rita"));
    });

    test("my own under a tombstone too", async () => {
        await seed({ [logDoc("toms", id("dan"))]: { uid: DAN, since: at(1) } });
        await h.verifiedOnly(c(DAN), close("dan", "toms"));
    });

    test.each<[string, string, string, string[]]>([
        ["a former member's, by the list's creator", ALICE, "shared", ["rita"]],
        ["a former member's, by a member", CAROL, "shared", ["rita"]],
        [
            "anyone's of a list that is not shared, by its creator",
            ALICE,
            "private",
            ["rita", "bob"],
        ],
    ])("verified only: %s", async (_, uid, lid, names) => {
        for (const name of names) await h.verifiedOnly(c(uid), close(name, lid));
    });

    test("denied: a current member's, till they are gone, and the creator's, also when she left", async () => {
        for (const uid of [ALICE, CAROL]) await assertFails(close("bob")(c(uid).verified));
        await gone(`households/${HOME}/members/${ALICE}`);
        for (const uid of [BOB, CAROL]) await assertFails(close("alice")(c(uid).verified));
        await gone(`households/${HOME}/members/${BOB}`);
        await assertSucceeds(close("bob")(c(CAROL).verified));
    });

    test.each(OTHERS)("denied: another's, by %s", async (_, uid, lid) => {
        await seed({ [logDoc(lid, id("tom"))]: { uid: TOM, since: at(1) } });
        await assertFails(close("tom", lid)(c(uid).verified));
        await assertSucceeds(close("tom", lid)(c(ALICE).verified));
    });

    test("denied: a former member's, by a tombstone member", async () => {
        await seed({ [logDoc("toms", id("rita"))]: { uid: RITA, since: at(1) } });
        await onlyWhileLive(close("rita", "toms"));
    });

    test.each<[string, Fields]>([
        ["another's uid in place of null", { ...CLOSE, uid: CAROL }],
        ["my own uid", { until: NOW }],
        ["no uid", { ...CLOSE, uid: firebase.firestore.FieldValue.delete() }],
        ["no until", { uid: null }],
        ["an until of the phone's own", { ...CLOSE, until: at(9) }],
        ["another since", { ...CLOSE, since: at(1) }],
        ["another key", { ...CLOSE, name: "Rita" }],
    ])("denied: my own and a former member's, with %s", async (_, wrong) => {
        for (const [name, uid] of [
            ["bob", BOB],
            ["rita", CAROL],
        ] as const) {
            await assertFails(close(name, "shared", wrong)(c(uid).verified));
            await assertSucceeds(close(name)(c(uid).verified));
        }
    });

    test("denied: a second time, and a uid put back, mine or another's", async () => {
        await close("bob")(c(BOB).verified);
        for (const uid of [ALICE, BOB, CAROL])
            for (const lid of ["private", "shared"])
                for (const name of lid === "shared" ? ["bob", "closed"] : ["closed"]) {
                    const doc = c(uid).verified.doc(logDoc(lid, id(name)));
                    for (const data of [CLOSE, { until: NOW }, { uid }, { uid, until: NOW }])
                        await assertFails(doc.update(data));
                    await assertFails(doc.set({ uid, since: NOW }));
                }
    });
});

// trace: M3-09.1 ITEM-06.10
describe("deleting a list with a history", () => {
    // Every log of a list has the entries 0, 2, 3 and 5, each made at that time, as the logs LOGS and carol's are; the
    // history starts at 3, so a member deletes the entries 3 and 5, and of the logs only bob's.
    const TIMES = [0, 2, 3, 5];
    const HERS = { [id("carol")]: { uid: CAROL, since: at(2) } };
    const ALL = [...Object.keys(LOGS), id("carol")];
    const DELETING: Fields = { historyFrom: at(3), deleting: true };
    const entry = (lid: string, log: string, ms: number): string =>
        `${logDoc(lid, id(log))}/changes/${id(String(ms))}`;
    const remove =
        (...paths: string[]): Request =>
        (db) => {
            const batch = db.batch();
            for (const p of paths) batch.delete(db.doc(p));
            return batch.commit();
        };
    const logsOf = (lid: string): Record<string, Fields> => {
        const docs: Record<string, Fields> = {};
        for (const [log, data] of Object.entries({ ...LOGS, ...HERS })) {
            docs[logDoc(lid, log)] = data;
            for (const ms of TIMES) docs[entry(lid, log, ms)] = { item: id("item"), at: at(ms) };
        }
        return docs;
    };
    const CLEARED: Fields = { historyCleared: true, updatedAt: NOW };
    const update =
        (lid: string, data = CLEARED): Request =>
        (db) =>
            db.doc(listDoc(lid)).update(data);
    beforeEach(async () => {
        await seedLists(DELETING);
        for (const lid of Object.keys(LISTS)) await seed(logsOf(lid));
    });

    test.each(["private", "shared"])(
        "verified only: the creator, each entry and log of the %s list, 10 a page",
        async (lid) => {
            const paths = ALL.flatMap((log) => TIMES.map((ms) => entry(lid, log, ms)));
            await h.verifiedOnly(c(ALICE), remove(...paths.slice(0, 10)));
            await h.verifiedOnly(c(ALICE), remove(...paths.slice(10)));
            await h.verifiedOnly(c(ALICE), remove(...ALL.map((log) => logDoc(lid, log))));
        },
    );

    test("verified only: a member, the entries and logs from historyFrom on, 5 a page; no older one", async () => {
        const db = c(CAROL).verified;
        const late = ALL.flatMap((log) => [3, 5].map((ms) => entry("shared", log, ms)));
        for (const log of ALL)
            for (const ms of [0, 2]) await assertFails(remove(entry("shared", log, ms))(db));
        await assertFails(remove(...late.slice(0, 4), entry("shared", "bob", 2))(db));
        await h.verifiedOnly(c(CAROL), remove(...late.slice(0, 5)));
        await h.verifiedOnly(c(CAROL), remove(...late.slice(5)));
        for (const log of ALL.filter((l) => l !== id("bob")))
            await assertFails(remove(logDoc("shared", log))(db)); // her own too
        await h.verifiedOnly(c(CAROL), remove(logDoc("shared", id("bob"))));
    });

    test("denied: while the list is not deleting, also of my own; with the flag in the same batch", async () => {
        const [own, log] = [entry("shared", "bob", 5), logDoc("shared", id("bob"))];
        for (const more of [{}, { deleting: false }]) {
            await seedLists({ historyFrom: at(3), ...more });
            for (const uid of [ALICE, BOB, CAROL, RITA])
                for (const name of ALL)
                    for (const path of [entry("shared", name, 5), logDoc("shared", name)])
                        await assertFails(remove(path)(c(uid).verified));
        }
        for (const path of [own, log]) {
            const batch = c(BOB).verified.batch();
            batch.update(c(BOB).verified.doc(listDoc("shared")), {
                deleting: true,
                updatedAt: NOW,
            });
            await assertFails(batch.delete(c(BOB).verified.doc(path)).commit());
        }
        await seedLists(DELETING);
        await assertSucceeds(remove(own, log)(c(BOB).verified));
    });

    // As an item's delete: two apps can finish one list, so a page may hold what the other has deleted.
    test("one that is gone already, while the list is there; nothing once it is gone", async () => {
        const [gone, log] = [entry("shared", "bob", 9), logDoc("shared", id("none"))];
        for (const uid of [ALICE, CAROL]) await h.verifiedOnly(c(uid), remove(gone, log));
        for (const uid of [RITA, EVE])
            for (const path of [gone, log]) await assertFails(remove(path)(c(uid).verified));
        await onlyWhileLive(remove(entry("toms", "bob", 9)), remove(logDoc("toms", id("none"))));
        await seedLists({ historyFrom: at(3) });
        for (const path of [gone, log]) await assertFails(remove(path)(c(ALICE).verified));
        await env.withSecurityRulesDisabled((a) => a.firestore().doc(listDoc("shared")).delete());
        for (const uid of [ALICE, BOB])
            for (const path of [gone, entry("shared", "bob", 5), logDoc("shared", id("bob"))])
                await assertFails(remove(path)(c(uid).verified));
    });

    test.each(OTHERS)(
        "denied: an entry, a log, historyCleared and the list, by %s",
        async (_, uid, lid) => {
            // Their own open log too, and an entry of it.
            const [log, own] = [logDoc(lid, id(uid)), entry(lid, uid, 5)];
            await seed({ [log]: { uid, since: at(5) }, [own]: { item: id("item"), at: at(5) } });
            for (const path of [entry(lid, "bob", 5), logDoc(lid, id("bob")), log, own])
                await assertFails(remove(path)(c(uid).verified));
            await assertFails(update(lid)(c(uid).verified));
            await seedLists({ ...DELETING, historyCleared: true });
            await assertFails(remove(listDoc(lid))(c(uid).verified));
            await assertSucceeds(remove(listDoc(lid))(c(ALICE).verified));
        },
    );

    test("denied: an entry, a log and historyCleared, by a tombstone member", () =>
        onlyWhileLive(
            remove(entry("toms", "bob", 5)),
            remove(logDoc("toms", id("bob"))),
            update("toms"),
        ));

    test("denied: the list once it is cleared, by a tombstone member", async () => {
        await seedLists({ ...DELETING, historyCleared: true });
        await onlyWhileLive(remove(listDoc("toms")));
    });

    test.each(PEOPLE)(
        "verified only: historyCleared, then the list, by %s",
        async (_, uid, lid) => {
            await assertFails(remove(listDoc(lid))(c(uid).verified));
            await h.verifiedOnly(c(uid), update(lid));
            await h.verifiedOnly(c(uid), remove(listDoc(lid)));
        },
    );

    test("with historyPrivate only the creator sets historyCleared; then a member deletes the list too", async () => {
        await seedLists({ ...DELETING, historyPrivate: true });
        for (const uid of [BOB, CAROL]) await assertFails(update("shared")(c(uid).verified));
        await h.verifiedOnly(c(ALICE), update("shared"));
        await h.verifiedOnly(c(CAROL), remove(listDoc("shared")));
    });

    const OUT = firebase.firestore.FieldValue.delete();
    test.each<[string, Fields, Fields?]>([
        ["on a list that is not deleting", CLEARED, { deleting: false }],
        ["together with the flag", { ...CLEARED, deleting: true }, { deleting: false }],
        ["of false", { ...CLEARED, historyCleared: false }],
        ["taken out again", { ...CLEARED, historyCleared: OUT }, { historyCleared: true }],
        ["without updatedAt", { historyCleared: true }],
        ["with an updatedAt of the phone's own", { ...CLEARED, updatedAt: at(9) }],
        ["with a rename", { ...CLEARED, name: "Food" }],
        ["with the flag taken back", { ...CLEARED, deleting: false }],
        ["with historyFrom taken out", { ...CLEARED, historyFrom: OUT }],
        [
            "with historyPrivate taken out",
            { ...CLEARED, historyPrivate: OUT },
            { historyPrivate: true },
        ],
        ["with a stop-share", { ...CLEARED, sharedWith: null }],
    ])("denied: historyCleared %s", async (_, data, stored = {}) => {
        await seedLists({ ...DELETING, ...stored });
        await assertFails(update("shared", data)(c(ALICE).verified));
        await seedLists(DELETING);
        await assertSucceeds(update("shared")(c(ALICE).verified));
    });

    test("denied: the list with a historyCleared that is not true, or not deleting; without a history as before", async () => {
        for (const more of [{ historyCleared: false }, { historyCleared: true, deleting: false }]) {
            await seedLists({ ...DELETING, ...more });
            for (const uid of [ALICE, CAROL])
                await assertFails(remove(listDoc("shared"))(c(uid).verified));
        }
        await seedLists({ deleting: true });
        await h.verifiedOnly(c(CAROL), remove(listDoc("shared")));
    });

    // Accepted: nobody but the creator could finish a private list before the share either.
    test("a deleting list can still be shared; the older entries and logs then are the creator's to delete", async () => {
        const share = { sharedWith: HOME, historyFrom: NOW, historyPrivate: true, updatedAt: NOW };
        await h.verifiedOnly(c(ALICE), update("private", share));
        const paths = [entry("private", "bob", 5), logDoc("private", id("bob"))];
        for (const path of paths) await assertFails(remove(path)(c(CAROL).verified));
        await assertSucceeds(remove(...paths)(c(ALICE).verified));
    });

    // The whole way, with historyCleared set too early (a mistake in the pass, or a modified app); then eve, who
    // knows the id, makes the list again.
    test("denied: what a historyCleared set too early left behind, to read or delete once the list is made again", async () => {
        const lid = id("again");
        await seed({
            [listDoc(lid)]: { ...LISTS.shared, historyFrom: at(3) },
            ...logsOf(lid),
        });
        const alice = c(ALICE).verified;
        await assertSucceeds(update(lid, { deleting: true, updatedAt: NOW })(alice));
        await assertSucceeds(update(lid)(alice));
        await assertSucceeds(remove(listDoc(lid))(alice));
        const eve = c(EVE).verified;
        const fresh = { ...plain(EVE, null), createdAt: NOW, updatedAt: NOW, itemCount: 0 };
        await assertSucceeds(eve.doc(listDoc(lid)).set(fresh));
        await assertSucceeds(update(lid, { historyFrom: NOW, updatedAt: NOW })(eve));
        const made: unknown = (await eve.doc(listDoc(lid)).get()).get("createdAt");
        const logs = eve.collection(`${listDoc(lid)}/history`);
        await assertFails(logs.where("since", ">=", at(0)).get());
        expect((await logs.where("since", ">=", made).get()).empty).toBe(true);
        for (const log of ALL) {
            await assertFails(eve.doc(logDoc(lid, log)).get());
            for (const ms of TIMES) await assertFails(eve.doc(entry(lid, log, ms)).get());
            const left = eve.collection(`${logDoc(lid, log)}/changes`);
            await assertFails(left.where("at", ">=", at(0)).get());
            expect((await left.where("at", ">=", made).get()).empty).toBe(true);
        }
        // Nor can she delete a log to make it again as hers, which would show her its entries.
        await assertSucceeds(update(lid, { deleting: true, updatedAt: NOW })(eve));
        for (const log of ALL) await assertFails(remove(logDoc(lid, log))(eve));
        await assertFails(remove(entry(lid, "bob", 5))(eve));
    });
});

// trace: M3-08.1.1 ITEM-06.6
// trace: M3-08.1.1.1 ITEM-06.6
// trace: M3-08.1.2 ITEM-06.6
describe("writing an entry with its change", () => {
    const cid = (n: number): string => `${String(n).padStart(8, "0")}${"x".repeat(12)}`;
    const itemDoc = (lid: string, iid = id("item")): string => `${listDoc(lid)}/items/${iid}`;
    const plus = (n: number): unknown => firebase.firestore.FieldValue.increment(n);
    const MILK: Fields = { name: "Milk", have: false, releaseYear: 1999, createdAt: at(0) };
    const NEW: Fields = { ...MILK, reReleaseYear: 2009, createdAt: NOW };
    const BARE_TICK: Fields = { before: { have: false }, after: { have: true } };
    const TICK: Fields = { ...BARE_TICK, name: "Milk" };
    const RENAME: Fields = { before: { name: "Milk" }, after: { name: "Oat milk" } };
    const GONE: Fields = { before: MILK, after: null };
    // What is written to the item (null: its delete; `add`: a new one), the counts it moves (none: an edit) and its
    // entry. ALONE, a removal of an item that is not there, writes no item: only the entry's own rule judges it.
    type Change = { item?: Fields | null; counts?: [number, number]; add?: true; entry: Fields };
    const RENAMED: Change = { item: { name: "Oat milk" }, entry: RENAME };
    const TICKED: Change = { item: { have: true }, counts: [0, 1], entry: TICK };
    const REMOVED: Change = { item: null, counts: [-1, 0], entry: GONE };
    const ADDED: Change = {
        ...{ item: NEW, counts: [1, 0], add: true },
        entry: { before: null, after: NEW },
    };
    const ALONE: Change = { entry: { ...GONE, item: id("gone") } };
    const CLEARED: Change = {
        item: { releaseYear: firebase.firestore.FieldValue.delete() },
        entry: { before: { releaseYear: 1999 }, after: {}, name: "Milk" },
    };
    const write =
        (uid: string, change: Change, more: Fields = {}, lid = "shared", log = uid, n = cid(9)) =>
        async (db: h.Db): Promise<void> => {
            const iid = id(change.add ? "new" : "item");
            const by = { updatedAt: NOW, updatedBy: uid };
            const batch = db.batch();
            const doc = db.doc(itemDoc(lid, iid));
            if (change.item === null) batch.delete(doc);
            else if (change.add) batch.set(doc, { createdBy: uid, ...change.item, ...by });
            else if (change.item) batch.update(doc, { ...change.item, ...by });
            const [items, haves] = change.counts ?? [0, 0];
            const counts = { itemCount: plus(items), haveCount: plus(haves), countedItem: iid };
            if (change.counts) batch.update(db.doc(listDoc(lid)), { ...counts, updatedAt: NOW });
            const entry = { item: iid, at: NOW, base: null, ...change.entry, ...more };
            batch.set(db.doc(`${logDoc(lid, id(log))}/changes/${n}`), entry);
            await batch.commit();
        };
    const stored = async (path: string): Promise<unknown> =>
        (await c(ALICE).verified.doc(path).get()).data();
    const films = (from = 3): Promise<void> =>
        seedLists({ historyFrom: at(from), kind: "COLLECTION" });
    // Each list has the item and LOGS, eve's and dan's too; each log an entry 1, a change, 2, its Undo, and 0,
    // a Redo.
    beforeEach(async () => {
        await films();
        const logs = { ...LOGS };
        for (const uid of [EVE, DAN]) logs[id(uid)] = { uid, since: at(5) };
        const docs: Record<string, Fields> = {};
        for (const lid of Object.keys(LISTS)) {
            docs[itemDoc(lid)] = { ...MILK, createdBy: ALICE, updatedAt: at(0), updatedBy: ALICE };
            for (const [log, data] of Object.entries(logs)) {
                docs[logDoc(lid, log)] = data;
                docs[`${logDoc(lid, log)}/changes/${cid(1)}`] = { ...RENAME, at: at(5) };
                docs[`${logDoc(lid, log)}/changes/${cid(2)}`] = { ...RENAME, undoes: cid(1) };
                docs[`${logDoc(lid, log)}/changes/${cid(0)}`] = { ...RENAME, redoes: cid(2) };
            }
        }
        await seed(docs);
    });

    test.each<[string, Change, Fields]>([
        ["an add", ADDED, {}],
        ["a rename, its base a time", RENAMED, { base: at(5) }],
        ["a tick", TICKED, {}],
        ["a tick under a name the item no longer has", TICKED, { name: "a".repeat(200) }],
        ["a removal", REMOVED, { before: { ...MILK, name: "a".repeat(200), createdAt: NOW } }],
        ["a removal of an item I had added", REMOVED, { mine: true }],
        ["a cleared year", CLEARED, { name: "Oat milk" }],
        ["an Undo", RENAMED, { undoes: cid(1) }],
        ["the second Undo of a conflict", RENAMED, { undoes: cid(2), step: "before" }],
        ["an Undo of a Redo, the first of a conflict", RENAMED, { undoes: cid(0), step: "other" }],
        ["a Redo", RENAMED, { redoes: cid(2), step: "before" }],
        ["the second Redo of a conflict", RENAMED, { redoes: cid(0), step: "other" }],
        ["an Undo of a late Undo", RENAMED, { undoes: cid(2), step: "late" }],
        ["an Undo of a late Redo", RENAMED, { undoes: cid(0), step: "late" }],
        [
            "a late step of a change's Undo, the writer's word",
            RENAMED,
            { undoes: cid(1), step: "late" },
        ],
    ])("verified only: %s, by a member and by a list's creator", async (_, change, more) => {
        await h.verifiedOnly(c(BOB), write(BOB, change, more));
        await h.verifiedOnly(c(ALICE), write(ALICE, change, more, "private"));
        expect(await stored(`${logDoc("shared", id("bob"))}/changes/${cid(9)}`)).toBeDefined();
    });

    // The heaviest batch (ADR 0006): the adder's membership is read too.
    test("verified only: an Undo of a removal, of an item another member added; not of one who left", async () => {
        const back = (createdBy: string): Request => {
            const item = { ...MILK, createdBy };
            const entry = { before: null, after: MILK, undoes: cid(1) };
            return write(BOB, { item, counts: [1, 0], add: true, entry });
        };
        await assertFails(back(RITA)(c(BOB).verified));
        await h.verifiedOnly(c(BOB), back(CAROL));
        expect(await stored(itemDoc("shared", id("new")))).toMatchObject({ createdBy: CAROL });
    });

    // Each differs from an allowed one of the first test in one thing.
    test.each<[string, Change, Fields]>([
        ["another time", RENAMED, { at: at(9) }],
        ["an unknown key", RENAMED, { color: "red" }],
        ["a move's mark on a rename", RENAMED, { move: true }],
        ["a move's mark on a rename, with a name", RENAMED, { move: true, name: "Milk" }],
        ["a move's mark on a tick", TICKED, { move: true }],
        ["a move's mark on an add", ADDED, { move: true }],
        ["a move's mark on a removal", REMOVED, { move: true }],
        ["a move's mark of false", TICKED, { move: false }],
        ["a place on a tick", TICKED, { before: { have: false, place: "G" } }],
        ["a base that is no time", RENAMED, { base: "now" }],
        ["another key in before", RENAMED, { before: { name: "Milk", color: "red" } }],
        ["createdAt on an edit", RENAMED, { before: {}, after: { createdAt: at(0) }, name: "A" }],
        ["a before that is a text", RENAMED, { before: "Milk" }],
        ["a name of 201 characters in before", RENAMED, { before: { name: "a".repeat(201) } }],
        ["a have in before that is no bool", TICKED, { before: { have: 0 } }],
        ["a year of 1899 in before", CLEARED, { before: { releaseYear: 1899 } }],
        ["a re-release year of 1899", CLEARED, { before: { reReleaseYear: 1899 } }],
        ["createdBy in after", RENAMED, { after: { name: "Oat milk", createdBy: ALICE } }],
        ["updatedBy in after", RENAMED, { after: { name: "Oat milk", updatedBy: BOB } }],
        ["an after the item does not hold", RENAMED, { after: { name: "Skimmed milk" } }],
        ["an after with one wrong field", RENAMED, { after: { name: "Oat milk", have: true } }],
        ["an after of null while the item stays", RENAMED, GONE],
        ["neither before nor after", REMOVED, { before: null }],
        ["a year cleared that the item still has", RENAMED, { before: { releaseYear: 1999 } }],
        ["an empty item", ALONE, { item: "" }],
        ["an item with a /", ALONE, { item: "a/items/b" }],
        ["an item of 1,501 characters", ALONE, { item: "a".repeat(1501) }],
        ["an item that is a number", ALONE, { item: 7 }],
        ["an item that did not change", { entry: { ...TICK, after: { have: false } } }, {}],
        ["an add without createdAt", ADDED, { after: { name: "Milk", have: false } }],
        ["a removal without have", REMOVED, { before: { name: "Milk", createdAt: at(0) } }],
        ["a removal without a name", REMOVED, { before: { have: false, createdAt: at(0) } }],
        ["a createdAt that is no time", REMOVED, { before: { ...MILK, createdAt: 0 } }],
        ["no name on a tick", { ...TICKED, entry: BARE_TICK }, {}],
        ["a blank name on a tick", TICKED, { name: " " }],
        ["a name of 201 characters on a tick", TICKED, { name: "a".repeat(201) }],
        ["a name that is no text on a tick", TICKED, { name: 7 }],
        ["a name on a rename", RENAMED, { name: "Milk" }],
        ["a name on an add", ADDED, { name: "Milk" }],
        ["a name on a removal", REMOVED, { name: "Milk" }],
        ["mine on a rename", RENAMED, { mine: true }],
        ["a mine of false", REMOVED, { mine: false }],
        ["a step without an Undo or Redo", RENAMED, { step: "other" }],
        ["a late step without an Undo", RENAMED, { step: "late" }],
        ["a late step of a Redo", RENAMED, { redoes: cid(2), step: "late" }],
        ["another step", RENAMED, { undoes: cid(1), step: "both" }],
        ["a step of null", RENAMED, { undoes: cid(1), step: null }],
        ["both an Undo and a Redo", RENAMED, { undoes: cid(2), redoes: cid(2) }],
        ["an Undo of null", RENAMED, { undoes: null }],
        ["a Redo of null", RENAMED, { redoes: null }],
        ["an Undo and a Redo of null", RENAMED, { undoes: cid(1), redoes: null }],
        ["a Redo and an Undo of null", RENAMED, { undoes: null, redoes: cid(2) }],
        ["an Undo of an entry its log does not hold", RENAMED, { undoes: cid(3) }],
        ["a Redo of an entry its log does not hold", RENAMED, { redoes: cid(3) }],
        ["an Undo of itself", RENAMED, { undoes: cid(9) }],
        ["a Redo of itself", RENAMED, { redoes: cid(9) }],
        ["a Redo of a change, not of its Undo", RENAMED, { redoes: cid(1) }],
        ["an Undo of an id with a / after it", RENAMED, { undoes: `${cid(1)}/` }],
        ["a Redo of an id with a / after it", RENAMED, { redoes: `${cid(2)}/` }],
        ["an Undo of a list of an id", RENAMED, { undoes: [cid(1)] }],
    ])("denied, with its change: %s", async (_, change, more) => {
        await assertFails(write(BOB, change, more)(c(BOB).verified));
        expect(await stored(itemDoc("shared"))).toMatchObject(MILK);
    });

    test("an id of 19 or 21 characters or with a _ is denied; an item's of 1,500 characters is not", async () => {
        for (const n of [cid(9).slice(1), `${cid(9)}x`, `${cid(9).slice(1)}_`])
            await assertFails(write(BOB, RENAMED, {}, "shared", BOB, n)(c(BOB).verified));
        await assertSucceeds(write(BOB, ALONE, { item: "a".repeat(1500) })(c(BOB).verified));
    });

    test("denied, with its change: in another's log, a closed one or one that is not there", async () => {
        for (const log of ["alice", "closed", "none"])
            await assertFails(write(BOB, RENAMED, {}, "shared", log)(c(BOB).verified));
        for (const log of ["bob", "closed"])
            await assertFails(write(ALICE, RENAMED, {}, "shared", log)(c(ALICE).verified));
        expect(await stored(itemDoc("shared"))).toMatchObject(MILK);
    });

    // trace: M3-09 ITEM-06.12
    test("denied, with its change: into my log once it is closed; a new one takes both", async () => {
        const db = c(BOB).verified;
        await db.doc(logDoc("shared", id("bob"))).update({ uid: null, until: NOW });
        await assertFails(write(BOB, RENAMED)(db));
        expect(await stored(itemDoc("shared"))).toMatchObject(MILK);
        await db.doc(logDoc("shared", id("new"))).set({ uid: BOB, since: NOW });
        await assertSucceeds(write(BOB, RENAMED, {}, "shared", "new")(db));
    });

    // H9: bob's log is from 5 ms, alice's from 0; hers, on her own list, always counts.
    test("denied: in my log from before the last share or my return, but not on my own list", async () => {
        const joined = async (ms: number): Promise<void> => {
            for (const uid of [ALICE, BOB])
                await seed({ [`households/${HOME}/members/${uid}`]: { joinedAt: at(ms) } });
        };
        await joined(6);
        await assertFails(write(BOB, RENAMED)(c(BOB).verified));
        await assertSucceeds(write(ALICE, RENAMED)(c(ALICE).verified));
        await joined(5);
        await films(6);
        await assertFails(write(BOB, TICKED)(c(BOB).verified));
        // Entry 1 is from 5 ms: the creator undoes a change from before the share.
        const back = write(ALICE, RENAMED, { undoes: cid(1) }, "shared", ALICE, cid(8));
        await assertSucceeds(back(c(ALICE).verified));
        await films(5);
        await assertSucceeds(write(BOB, TICKED)(c(BOB).verified));
    });

    test("denied: on a list without a history, a deleting one, or one whose sharedWith is a number", async () => {
        await seed({
            "households/42": { name: "Home", ownerUid: EVE, deleted: false },
            [`households/42/members/${BOB}`]: { joinedAt: at(0) },
        });
        for (const wrong of [{}, { historyFrom: at(3), deleting: true }]) {
            await seedLists(wrong);
            for (const uid of [ALICE, BOB]) await assertFails(write(uid, ALONE)(c(uid).verified));
        }
        await seedLists({ historyFrom: at(3), sharedWith: 42 });
        await assertFails(write(BOB, ALONE)(c(BOB).verified));
        await assertSucceeds(write(ALICE, ALONE)(c(ALICE).verified));
    });

    test.each(OTHERS)("denied: by %s, into their own log", async (_, uid, lid) => {
        await seed({ [logDoc(lid, id(uid))]: { uid, since: at(5) } });
        await assertFails(write(uid, ALONE, {}, lid)(c(uid).verified));
    });

    test("denied: by a tombstone member", () => onlyWhileLive(write(DAN, ALONE, {}, "toms")));

    // H2: bob's second log has the entry 3, an Undo, which neither an Undo nor a Redo in his first may name.
    test("denied, with its change: an Undo or Redo of an entry in my other log", async () => {
        const two = logDoc("shared", id("two"));
        await seed({
            [two]: { uid: BOB, since: at(6) },
            [`${two}/changes/${cid(3)}`]: { ...RENAME, undoes: cid(2) },
        });
        const back = (key: string, log: string, n: number): Promise<void> =>
            write(BOB, RENAMED, { [key]: cid(3) }, "shared", log, cid(n))(c(BOB).verified);
        await assertFails(back("undoes", "bob", 9));
        await assertFails(back("redoes", "bob", 9));
        expect(await stored(itemDoc("shared"))).toMatchObject(MILK);
        await assertSucceeds(back("undoes", "two", 9));
        await assertSucceeds(back("redoes", "two", 8));
    });

    // Ruling 7978532697 on #1299: a step names the one before it of the same change, so once one is refused, those
    // after it are too, and nobody's later change is overwritten.
    test("after a refused tick, Undo or Redo of mine, the next step is refused too", async () => {
        const untick: Change = {
            ...{ item: { have: false }, counts: [0, -1] },
            entry: { before: { have: true }, after: { have: false }, name: "Milk" },
        };
        const step = (uid: string, change: Change, n: number, more: Fields = {}): Promise<void> =>
            write(uid, change, more, "shared", uid, cid(n))(c(uid).verified);
        const has = async (have: boolean, updatedBy: string): Promise<void> => {
            expect(await stored(itemDoc("shared"))).toMatchObject({ have, updatedBy });
        };
        await step(ALICE, TICKED, 3);
        await assertFails(step(BOB, TICKED, 3)); // a second tick (#207)
        await assertFails(step(BOB, untick, 4, { undoes: cid(3) }));
        await has(true, ALICE);
        await step(BOB, untick, 5);
        await step(ALICE, TICKED, 4);
        await assertFails(step(BOB, TICKED, 6, { undoes: cid(5) }));
        await assertFails(step(BOB, untick, 7, { redoes: cid(6) }));
        await has(true, ALICE);
        await step(BOB, untick, 8);
        await step(BOB, TICKED, 9, { undoes: cid(8) });
        await step(ALICE, untick, 5);
        await assertFails(step(BOB, untick, 10, { redoes: cid(9) }));
        await assertFails(step(BOB, TICKED, 11, { undoes: cid(10) }));
        await has(false, ALICE);
    });

    // H5: bob's late Undo lands on alice's unseen name. His next Undo names it and shows her name, and is walked back.
    test("an Undo of a late Undo gives the name that it replaced; its Redo has no late step", async () => {
        const step = (uid: string, from: string, to: string, n: number, more: Fields = {}) => {
            const change = {
                item: { name: to },
                entry: { before: { name: from }, after: { name: to } },
            };
            return write(uid, change, more, "shared", uid, cid(n))(c(uid).verified);
        };
        const named = async (name: string): Promise<void> => {
            expect(await stored(itemDoc("shared"))).toMatchObject({ name });
        };
        await step(BOB, "Milk", "Skimmed milk", 3);
        await step(ALICE, "Skimmed milk", "Oat milk", 3);
        await step(BOB, "Skimmed milk", "Milk", 4, { undoes: cid(3) });
        await named("Milk");
        await step(BOB, "Milk", "Oat milk", 5, { undoes: cid(4), step: "late" });
        await named("Oat milk");
        await assertFails(step(BOB, "Oat milk", "Milk", 6, { redoes: cid(5), step: "late" }));
        await named("Oat milk");
        await step(BOB, "Oat milk", "Milk", 6, { redoes: cid(5) });
        await named("Milk");
    });

    // Accepted limits: an older version writes no entries (H13); a removal's entry of a gone item is the writer's word.
    test("a change without an entry passes, and a removal's entry of an item that is gone", async () => {
        await assertSucceeds(write(BOB, ALONE)(c(BOB).verified));
        const tea = { name: "Tea", updatedAt: NOW, updatedBy: BOB };
        await assertSucceeds(c(BOB).verified.doc(itemDoc("shared")).update(tea));
    });

    // The list's own name (H12, H18): item is null, before and after hold the name alone, in the batch of the rename.
    // trace: M3-19 ITEM-06.11
    describe("of the list's name", () => {
        const FOOD: Fields = { item: null, before: { name: "List" }, after: { name: "Food" } };
        const LONGEST = "\u{1F3E0}".repeat(80); // a list name's bound, in code points
        const OUT = firebase.firestore.FieldValue.delete();
        // The list's update (null: none), by default the rename to the name in FOOD, and the entry, in one batch.
        const rename =
            (
                uid: string,
                more: Fields = {},
                list: Fields | null = {},
                lid = "shared",
                log = uid,
                n = cid(9),
            ) =>
            async (db: h.Db): Promise<void> => {
                const batch = db.batch();
                const update = { name: "Food", updatedAt: NOW, ...list };
                if (list) batch.update(db.doc(listDoc(lid)), update);
                const entry = Object.entries({ ...FOOD, at: NOW, base: null, ...more });
                const kept = Object.fromEntries(entry.filter(([, v]) => v !== OUT));
                batch.set(db.doc(`${logDoc(lid, id(log))}/changes/${n}`), kept);
                await batch.commit();
            };
        const nameOf = async (lid: string): Promise<unknown> =>
            (await c(ALICE).verified.doc(listDoc(lid)).get()).get("name");
        const HISTORY = { historyFrom: at(3) };

        test.each<[string, Fields, Fields?]>([
            ["a new name", {}],
            ["its base a time", { base: at(5) }],
            ["an old name the list no longer has", { before: { name: LONGEST } }],
            ["the longest name", { after: { name: LONGEST } }, { name: LONGEST }],
            ["the name it has already", { after: { name: "List" } }, { name: "List" }],
            ["an Undo", { undoes: cid(1) }],
            ["an Undo of a Redo", { undoes: cid(0) }],
            ["a Redo", { redoes: cid(2) }],
            ["the first Undo of a conflict", { undoes: cid(1), step: "other" }],
            ["the second Undo of a conflict", { undoes: cid(2), step: "before" }],
            ["a Redo of a conflict", { redoes: cid(2), step: "before" }],
            ["an Undo of a late Undo", { undoes: cid(2), step: "late" }],
            ["an Undo of a late Redo", { undoes: cid(0), step: "late" }],
        ])("verified only: %s, by a member and by a list's creator", async (_, more, list = {}) => {
            await h.verifiedOnly(c(BOB), rename(BOB, more, list));
            await h.verifiedOnly(c(ALICE), rename(ALICE, more, list, "private"));
            for (const lid of ["shared", "private"])
                expect(await nameOf(lid)).toBe(list.name ?? "Food");
        });

        test("a rename without an entry still passes (H13)", async () => {
            const renamed = { name: "Food", updatedAt: NOW };
            for (const uid of [ALICE, BOB])
                await h.verifiedOnly(c(uid), (db) => db.doc(listDoc("shared")).update(renamed));
        });

        // Each differs from an allowed one in one thing.
        test.each<[string, Fields]>([
            ["no item", { item: OUT }],
            ["the id of an item", { item: id("item") }],
            ["an empty item", { item: "" }],
            ["a before of null, as an add", { before: null }],
            ["an after of null, as a removal", { after: null }],
            ["no before", { before: OUT }],
            ["no after", { after: OUT }],
            ["an empty before", { before: {} }],
            ["an empty after", { after: {} }],
            ["a before that is a text", { before: "List" }],
            ["an after that is a text", { after: "Food" }],
            ["an item's field in before", { before: { name: "List", have: false } }],
            ["an item's field in after", { after: { name: "Food", have: false } }],
            ["the list's creator in before", { before: { name: "List", createdBy: ALICE } }],
            ["the list's creator in after", { after: { name: "Food", createdBy: ALICE } }],
            ["the list's household in after", { after: { name: "Food", sharedWith: HOME } }],
            ["an old name of 81 characters", { before: { name: "a".repeat(81) } }],
            ["a blank old name", { before: { name: " " } }],
            ["an old name that is no text", { before: { name: 7 } }],
            ["another new name than the list's", { after: { name: "Films" } }],
            ["an item's name beside them", { name: "Milk" }],
            ["mine", { mine: true }],
            ["a step without an Undo or Redo", { step: "other" }],
            ["a late step without an Undo", { step: "late" }],
            ["a late step of a Redo", { redoes: cid(2), step: "late" }],
            ["another step", { undoes: cid(1), step: "both" }],
            ["a step of null", { undoes: cid(1), step: null }],
            ["a move's mark", { move: true }],
            ["another time", { at: at(9) }],
            ["a base that is no time", { base: "now" }],
            ["no base", { base: OUT }],
            ["both an Undo and a Redo", { undoes: cid(2), redoes: cid(2) }],
            ["an Undo of null", { undoes: null }],
            ["an Undo of an entry its log does not hold", { undoes: cid(3) }],
            ["a Redo of a change, not of its Undo", { redoes: cid(1) }],
        ])("denied, with its rename: %s", async (_, more) => {
            await assertFails(rename(BOB, more)(c(BOB).verified));
            expect(await nameOf("shared")).toBe("List");
            await assertSucceeds(rename(BOB)(c(BOB).verified));
        });

        // The entry says that the list got the name it has, so that only the batch's update can be wrong.
        const SAME: Fields = { after: { name: "List" } };
        test("denied: without the rename, or beside another update of the list, which passes alone", async () => {
            const db = c(ALICE).verified;
            await assertFails(rename(ALICE, SAME, null)(db));
            await assertFails(rename(ALICE, {}, null)(db));
            const other = async (update: Fields): Promise<void> => {
                await seedLists({ ...HISTORY, sort: "HAND" });
                await db.doc(listDoc("shared")).update({ ...update, updatedAt: NOW });
                await seedLists({ ...HISTORY, sort: "HAND" });
                await assertFails(rename(ALICE, SAME, { ...update, name: "List" })(db));
            };
            for (const update of [{ sort: "KIND" }, { deleting: true }, { sharedWith: null }])
                await other(update);
            await assertSucceeds(rename(ALICE, SAME, { name: "List" })(db));
        });

        test("denied: beside a counted tick, which passes with its own entry", async () => {
            await assertFails(
                write(BOB, { ...TICKED, entry: { ...SAME, item: null, before: { name: "Food" } } })(
                    c(BOB).verified,
                ),
            );
            await assertSucceeds(write(BOB, TICKED)(c(BOB).verified));
        });

        test("denied: an item's change under an item of null", async () => {
            for (const change of [RENAMED, TICKED, REMOVED, ADDED])
                await assertFails(write(BOB, change, { item: null })(c(BOB).verified));
            expect(await stored(itemDoc("shared"))).toMatchObject(MILK);
        });

        test("denied, with its rename: in another's log, a closed one or one that is not there", async () => {
            for (const log of ["alice", "closed", "none"])
                await assertFails(rename(BOB, {}, {}, "shared", log)(c(BOB).verified));
            for (const log of ["bob", "closed"])
                await assertFails(rename(ALICE, {}, {}, "shared", log)(c(ALICE).verified));
            expect(await nameOf("shared")).toBe("List");
        });

        // H9: bob's log is from 5 ms, alice's from 0; hers, on her own list, always counts.
        test("denied: in my log from before the last share or my return, but not on my own list", async () => {
            await seedLists({ historyFrom: at(6) });
            await assertFails(rename(BOB)(c(BOB).verified));
            await assertSucceeds(rename(ALICE)(c(ALICE).verified));
            await seedLists(HISTORY);
            await seed({ [`households/${HOME}/members/${BOB}`]: { joinedAt: at(6) } });
            await assertFails(rename(BOB)(c(BOB).verified));
            await seed({ [`households/${HOME}/members/${BOB}`]: { joinedAt: at(5) } });
            await assertSucceeds(rename(BOB)(c(BOB).verified));
        });

        test("denied: on a list without a history or a deleting one", async () => {
            for (const wrong of [{}, { ...HISTORY, deleting: true }]) {
                await seedLists(wrong);
                for (const uid of [ALICE, BOB]) await assertFails(rename(uid)(c(uid).verified));
            }
        });

        test.each(OTHERS)("denied: by %s, into their own log", async (_, uid, lid) => {
            await seed({ [logDoc(lid, id(uid))]: { uid, since: at(5) } });
            await assertFails(rename(uid, {}, {}, lid)(c(uid).verified));
        });

        test("denied: by a tombstone member", () => onlyWhileLive(rename(DAN, {}, {}, "toms")));

        // The whole way (H2): each step names the one before it, and a Redo of the rename itself is refused.
        test("a rename, its Undo, which gives the old name back, and its Redo", async () => {
            const db = c(BOB).verified;
            const step = (n: number, from: string, to: string, more: Fields = {}): Promise<void> =>
                rename(
                    BOB,
                    { before: { name: from }, after: { name: to }, ...more },
                    { name: to },
                    ...(["shared", BOB, cid(n)] as const),
                )(db);
            await step(3, "List", "Food");
            await step(4, "Food", "List", { undoes: cid(3) });
            expect(await nameOf("shared")).toBe("List");
            await assertFails(step(5, "List", "Food", { redoes: cid(3) }));
            expect(await nameOf("shared")).toBe("List");
            await step(5, "List", "Food", { redoes: cid(4) });
            expect(await nameOf("shared")).toBe("Food");
        });

        // H5, SYNC-04.1 and .3: alice's name lay unseen under bob's; his Undo shows it, his next the name from before both.
        test("a rename in conflict: its Undo gives the other name, the next the one before both", async () => {
            const step = (
                n: number,
                from: string,
                to: string,
                more: Fields = {},
            ): Promise<void> => {
                const entry = { before: { name: from }, after: { name: to }, ...more };
                return rename(BOB, entry, { name: to }, "shared", BOB, cid(n))(c(BOB).verified);
            };
            await rename(ALICE)(c(ALICE).verified);
            await step(3, "List", "Films");
            await step(4, "Films", "Food", { undoes: cid(3), step: "other" });
            expect(await nameOf("shared")).toBe("Food");
            await step(5, "Food", "List", { undoes: cid(4), step: "before" });
            expect(await nameOf("shared")).toBe("List");
        });

        // Two blind renames: the later one wins, and its entry holds the old name its writer saw.
        test("two renames from one old name, each with its entry; the creator reads both", async () => {
            await assertSucceeds(rename(ALICE)(c(ALICE).verified));
            const films = { after: { name: "Films" } };
            await assertSucceeds(rename(BOB, films, { name: "Films" })(c(BOB).verified));
            expect(await nameOf("shared")).toBe("Films");
            for (const [log, name] of Object.entries({ alice: "Food", bob: "Films" }))
                expect(
                    await stored(`${logDoc("shared", id(log))}/changes/${cid(9)}`),
                ).toMatchObject({ ...FOOD, after: { name } });
        });
    });

    // A move in My order (H12, M2.md K16, K17): the mark `move`, the item's name, no base, and before and after with its
    // place alone or empty, in the batch of the move. PLACES is the stored order document's: item has none, moved has G.
    // trace: M3-25.1 ITEM-08.16
    describe("of a move", () => {
        const { FieldPath, FieldValue } = firebase.firestore;
        const OUT = FieldValue.delete();
        const PLACES: Fields = { [id("moved")]: "G" };
        const HISTORY = { historyFrom: at(3), sort: "HAND" };
        const orderDoc = (lid: string): string => `${listDoc(lid)}/order/hand`;
        const itemOf = (entry: Fields): string =>
            typeof entry.item === "string" ? entry.item : id("item");
        // The place the item gets (OUT: none any more; null: no move) and the entry, in one batch, as the app sends them.
        const move =
            (
                uid: string,
                more: Fields = {},
                place: unknown = "V",
                lid = "shared",
                log = uid,
                n = cid(9),
            ) =>
            async (db: h.Db): Promise<void> => {
                const entry = Object.entries({
                    ...{ item: id("item"), before: { place: "G000V" }, after: { place: "V" } },
                    ...{ at: NOW, base: null, name: "Milk", move: true, ...more },
                });
                const kept = Object.fromEntries(entry.filter(([, v]) => v !== OUT));
                const batch = db.batch();
                const order = db.doc(orderDoc(lid));
                if (place !== null)
                    batch.update(order, new FieldPath("placed", itemOf(kept)), place);
                batch.set(db.doc(`${logDoc(lid, id(log))}/changes/${n}`), kept);
                await batch.commit();
            };
        const placesOf = async (lid = "shared"): Promise<unknown> =>
            (await c(ALICE).verified.doc(orderDoc(lid)).get()).get("placed");
        const MOVED: Fields = { item: id("moved"), before: { place: "G" } };
        // An entry of the place the item has, without a move, which passes: only the entry's own rule judges it.
        const still = (uid: string, lid = "shared"): Request =>
            move(uid, { ...MOVED, after: { place: "G" } }, null, lid, uid, cid(10));
        const TAKEN_OUT: Fields = { ...MOVED, after: {}, undoes: cid(1) };
        beforeEach(async () => {
            await seedLists(HISTORY);
            const order = { start: id("item"), startedAt: at(0), placed: PLACES };
            await seed(Object.fromEntries(Object.keys(LISTS).map((lid) => [orderDoc(lid), order])));
        });

        test.each<[string, Fields, unknown?]>([
            ["a first move, from the place it was shown by", {}],
            ["a first move of an add not confirmed, from no place", { before: {} }],
            ["a second move", MOVED],
            ["a move under a name the item no longer has", { name: "a".repeat(200) }],
            ["to the longest place", { after: { place: "z".repeat(50) } }, "z".repeat(50)],
            ["from a place that nobody stored", { ...MOVED, before: { place: "W0000001AbV" } }],
            ["an Undo", { ...MOVED, undoes: cid(1) }],
            ["an Undo of a Redo", { ...MOVED, undoes: cid(0) }],
            ["an Undo that takes the place out again", TAKEN_OUT, OUT],
            ["a Redo", { ...MOVED, redoes: cid(2) }],
            ["a Redo that gives a place again", { before: {}, redoes: cid(2) }],
            ["a move of an item that is gone", { item: id("gone") }],
        ])(
            "verified only: %s, by a member and by a list's creator",
            async (_, more, place = "V") => {
                await h.verifiedOnly(c(BOB), move(BOB, more, place));
                await h.verifiedOnly(c(ALICE), move(ALICE, more, place, "private"));
                const after = { ...PLACES, [itemOf(more)]: place };
                for (const lid of ["shared", "private"])
                    expect(await placesOf(lid)).toEqual(place === OUT ? {} : after);
            },
        );

        test("a move that gives a neighbour a new place too (K4), and one without an entry", async () => {
            await assertSucceeds(move(BOB, {}, "V")(c(BOB).verified));
            const both = { ...PLACES, [id("item")]: "H", [id("next")]: "I" };
            const entry = { item: id("item"), before: { place: "V" }, after: { place: "H" } };
            const batch = c(BOB).verified.batch();
            batch.update(c(BOB).verified.doc(orderDoc("shared")), { placed: both });
            batch.set(c(BOB).verified.doc(`${logDoc("shared", id("bob"))}/changes/${cid(8)}`), {
                ...{ ...entry, at: NOW, base: null, name: "Milk", move: true },
            });
            await assertSucceeds(batch.commit());
            const alone = { placed: { ...both, [id("item")]: "X" } };
            for (const uid of [ALICE, BOB])
                await h.verifiedOnly(c(uid), (db) => db.doc(orderDoc("shared")).update(alone));
        });

        // Each differs from an allowed one in one thing.
        test.each<[string, Fields, unknown?]>([
            ["no name", { name: OUT }],
            ["a blank name", { name: " " }],
            ["a name of 201 characters", { name: "a".repeat(201) }],
            ["a name that is no text", { name: 7 }],
            ["no mark", { move: OUT }],
            ["a mark of false", { move: false }],
            ["a mark of null", { move: null }],
            ["a mark that is a text", { move: "true" }],
            ["a before of null", { before: null }],
            ["an after of null", { after: null }],
            ["both null", { before: null, after: null }],
            ["no before", { before: OUT }],
            ["no after", { after: OUT }],
            ["no after, its place taken out", { ...TAKEN_OUT, after: OUT }, OUT],
            ["a before that is a text", { before: "G000V" }],
            ["an after that is a text", { after: "V" }],
            ["another key in before", { before: { place: "G", have: false } }],
            ["another key alone in before", { before: { name: "Milk" } }],
            ["another key in after", { after: { place: "V", name: "Milk" } }],
            ["another key alone in after", { ...TAKEN_OUT, after: { name: "Milk" } }, OUT],
            ["my account id in before", { before: { place: LONG, createdBy: BOB } }],
            ["an empty old place", { before: { place: "" } }],
            ["an old place of 51 characters", { before: { place: "1".repeat(51) } }],
            ["an old place with a 0 at the end", { before: { place: "V0" } }],
            ["an old place with a space", { before: { place: "V V" } }],
            ["an old place that is no text", { before: { place: 7 } }],
            ["an old place of null", { before: { place: null } }],
            ["another place than the one written", { after: { place: "W" } }],
            ["the old place in after", { ...MOVED, after: { place: "G" } }],
            ["no place in after, one written", { ...MOVED, after: {} }],
            ["a place in after, it taken out", { ...TAKEN_OUT, after: { place: "V" } }, OUT],
            ["the old place in after, it taken out", { ...TAKEN_OUT, after: MOVED.before }, OUT],
            ["a base", { base: at(5) }],
            ["no base", { base: OUT }],
            ["another time", { at: at(9) }],
            ["a step of an Undo", { undoes: cid(1), step: "other" }],
            ["a late step of an Undo", { undoes: cid(2), step: "late" }],
            ["a step without an Undo", { step: "before" }],
            ["mine", { mine: true }],
            ["an unknown key", { color: "red" }],
            ["both an Undo and a Redo", { undoes: cid(2), redoes: cid(2) }],
            ["an Undo of null", { undoes: null }],
            ["an Undo of an entry its log does not hold", { undoes: cid(3) }],
            ["a Redo of a change, not of its Undo", { redoes: cid(1) }],
        ])("denied, with its move: %s", async (_, more, place = "V") => {
            await assertFails(move(BOB, more, place)(c(BOB).verified));
            expect(await placesOf()).toEqual(PLACES);
            await assertSucceeds(move(BOB)(c(BOB).verified));
        });

        // No move could be of these: no place is stored under such an id, so each entry stands alone.
        test("denied: an item of null, a number or an id of 19 or 21 characters", async () => {
            const [short, long] = [id("item").slice(1), `${id("item")}x`];
            for (const item of [null, 7, "", short, long, `${id("item").slice(1)}_`, "a/items/b"])
                await assertFails(move(BOB, { item, after: {} }, null)(c(BOB).verified));
        });

        test("denied: without the move, or for another item's place; on a list without an order", async () => {
            const db = c(BOB).verified;
            await assertFails(move(BOB, {}, null)(db));
            await assertFails(move(BOB, { ...MOVED, after: {} }, null)(db));
            const batch = db.batch();
            batch.update(db.doc(orderDoc("shared")), new FieldPath("placed", id("next")), "V");
            const entry = { item: id("item"), before: {}, after: { place: "V" }, name: "Milk" };
            const path = `${logDoc("shared", id("bob"))}/changes/${cid(9)}`;
            batch.set(db.doc(path), { ...entry, at: NOW, base: null, move: true });
            await assertFails(batch.commit());
            expect(await placesOf()).toEqual(PLACES);
            await env.withSecurityRulesDisabled((admin) =>
                admin.firestore().doc(orderDoc("shared")).delete(),
            );
            await assertFails(move(BOB, { after: {} }, null)(db));
        });

        // Accepted: the rules cannot tell a move to the place the item has from no move, as the order document has no
        // time of its last move; and two phones that make one move offline both send it, so the second must pass.
        test("a move to the place it has: my other phone made it first; and such an entry alone", async () => {
            const entry = (place: unknown, n: number): Promise<void> =>
                move(BOB, {}, place, "shared", BOB, cid(n))(c(BOB).verified);
            await assertSucceeds(entry("V", 7));
            await assertSucceeds(entry("V", 8));
            await assertSucceeds(entry(null, 9));
            for (const uid of [ALICE, BOB]) await h.verifiedOnly(c(uid), still(uid));
        });

        test("denied, with its move: in another's log, a closed one or one that is not there", async () => {
            for (const log of ["alice", "closed", "none"])
                await assertFails(move(BOB, {}, "V", "shared", log)(c(BOB).verified));
            for (const log of ["bob", "closed"])
                await assertFails(move(ALICE, {}, "V", "shared", log)(c(ALICE).verified));
            expect(await placesOf()).toEqual(PLACES);
        });

        // K11, H9: a move made offline while I was removed is refused with its entry; my next one goes into my new log.
        test("denied, with its move: into my log once it is closed; a new one takes both", async () => {
            const db = c(BOB).verified;
            await db.doc(logDoc("shared", id("bob"))).update({ uid: null, until: NOW });
            await assertFails(move(BOB)(db));
            expect(await placesOf()).toEqual(PLACES);
            await db.doc(logDoc("shared", id("new"))).set({ uid: BOB, since: NOW });
            await assertSucceeds(move(BOB, {}, "V", "shared", "new")(db));
        });

        // H9: bob's log is from 5 ms, alice's from 0; hers, on her own list, always counts.
        test("denied: in my log from before the last share or my return, but not on my own list", async () => {
            await seedLists({ ...HISTORY, historyFrom: at(6) });
            await assertFails(move(BOB)(c(BOB).verified));
            await assertSucceeds(move(ALICE)(c(ALICE).verified));
            await seedLists(HISTORY);
            await seed({ [`households/${HOME}/members/${BOB}`]: { joinedAt: at(6) } });
            await assertFails(move(BOB)(c(BOB).verified));
            await seed({ [`households/${HOME}/members/${BOB}`]: { joinedAt: at(5) } });
            await assertSucceeds(move(BOB)(c(BOB).verified));
        });

        test("denied: on a list without a history or a deleting one", async () => {
            for (const wrong of [{ sort: "HAND" }, { ...HISTORY, deleting: true }]) {
                await seedLists(wrong);
                for (const uid of [ALICE, BOB])
                    for (const request of [move(uid), still(uid)])
                        await assertFails(request(c(uid).verified));
            }
        });

        test.each(OTHERS)("denied: by %s, into their own log", async (_, uid, lid) => {
            await seed({ [logDoc(lid, id(uid))]: { uid, since: at(5) } });
            for (const request of [move(uid, {}, "V", lid), still(uid, lid)])
                await assertFails(request(c(uid).verified));
        });

        test("denied: by a tombstone member", () =>
            onlyWhileLive(still(DAN, "toms"), move(DAN, {}, "V", "toms")));

        // The whole way (H2, K16) of the move of an add not confirmed: its Undo takes the place out, its Redo puts it back.
        test("a move, its Undo and its Redo, each naming the one before it", async () => {
            const step = (n: number, more: Fields, place: unknown = "V"): Promise<void> =>
                move(BOB, more, place, "shared", BOB, cid(n))(c(BOB).verified);
            await step(3, { before: {} });
            await step(4, { before: { place: "V" }, after: {}, undoes: cid(3) }, OUT);
            expect(await placesOf()).toEqual(PLACES);
            await assertFails(step(5, { before: {}, redoes: cid(3) }));
            await step(5, { before: {}, redoes: cid(4) });
            expect(await placesOf()).toEqual({ ...PLACES, [id("item")]: "V" });
            await assertFails(step(7, { before: { place: "V" }, after: {}, undoes: cid(6) }, OUT));
        });
    });

    // From the spike (M3-06, ADR 0006), whose own rules are gone. Each phone is a new client, so none starts with
    // another's cache or network state. Bob's log holds one entry with a time, 1, at 5 ms.
    // trace: M3-06
    // trace: M3-09.2
    // trace: M3-24.9
    describe("the offline queue (JS SDK) and the order (at, then id)", () => {
        const phone = (): h.Db => h.connect(env, BOB).verified;
        const named = (name: string): Change => ({
            item: { name },
            entry: { before: { name: "Milk" }, after: { name } },
        });
        const rename = (db: h.Db, n: number, name: string, log = BOB): Promise<void> =>
            write(BOB, named(name), {}, "shared", log, cid(n))(db);
        const entries = (db: h.Db, log = BOB): firebase.firestore.CollectionReference =>
            db.collection(`${logDoc("shared", id(log))}/changes`);
        const inOrder = (db: h.Db): Query => entries(db).orderBy("at");
        const numbers = (result: firebase.firestore.QuerySnapshot): number[] =>
            result.docs.map((d) => Number(d.id.slice(0, 8)));

        test("two phones, both offline, each make a log: every change arrives, and both logs are mine", async () => {
            const phones = { phoneA: phone(), phoneB: phone() };
            const all = Object.entries(phones);
            await Promise.all(all.map(([, db]) => db.disableNetwork()));
            const queued = all.flatMap(([name, db]) => [
                db.doc(logDoc("shared", id(name))).set({ uid: BOB, since: NOW }),
                rename(db, 3, name, name),
            ]);
            await Promise.all(all.map(([, db]) => db.enableNetwork()));
            await Promise.all(queued);
            const logs = phone().collection(`${listDoc("shared")}/history`);
            const mine = await logs.where("uid", "==", BOB).get();
            expect(mine.docs.map((d) => d.id)).toEqual([BOB, "phoneA", "phoneB"].map(id));
            for (const [name] of all) {
                const theirs = entries(c(ALICE).verified, name).where("at", ">=", at(0));
                expect(numbers(await theirs.get())).toEqual([3]);
            }
        });

        test("an entry not sent yet is in the query without a range, not in one with it (H10)", async () => {
            const db = phone();
            await inOrder(db).get();
            await db.disableNetwork();
            const queued = rename(db, 3, "Oat milk");
            const cached = async (q: Query): Promise<number[]> =>
                numbers(await q.get({ source: "cache" }));
            expect(await cached(inOrder(db))).toEqual([1, 3]);
            expect(await cached(inOrder(db).where("at", ">=", at(0)))).toEqual([1]);
            await db.enableNetwork();
            await queued;
        });

        test("50 changes made offline arrive in the order they were made", async () => {
            const db = phone();
            await db.disableNetwork();
            const names = Array.from({ length: 50 }, (_, i) => `n${String(i)}`);
            const queued = names.map((name, i) => rename(db, i + 3, name));
            await db.enableNetwork();
            await Promise.all(queued);
            const result = await inOrder(db).get({ source: "server" });
            expect(numbers(result)).toEqual([1, ...names.map((_, i) => i + 3)]);
            expect(result.docs.slice(1).map((d): unknown => d.get("after.name"))).toEqual(names);
        });

        test("entries of one millisecond sort by the running number in their id, also across pages", async () => {
            for (const n of [7, 12, 5, 100])
                await seed({
                    [`${logDoc("shared", id(BOB))}/changes/${cid(n)}`]: { ...RENAME, at: at(6) },
                });
            const same = inOrder(c(BOB).verified).startAt(at(6));
            expect(numbers(await same.get())).toEqual([5, 7, 12, 100]);
            const others = entries(c(CAROL).verified).where("at", ">=", at(3));
            const page = await others.orderBy("at", "desc").limit(3).get();
            expect(numbers(page)).toEqual([100, 12, 7]);
            expect(numbers(await page.query.startAfter(page.docs[2]).get())).toEqual([5, 1]);
        });

        test("pending entries sort last, in their order, also when the phone's clock is behind", async () => {
            const db = phone();
            const ahead = firebase.firestore.Timestamp.fromMillis(Date.now() + 3_600_000);
            await seed({
                [`${logDoc("shared", id(BOB))}/changes/${cid(5)}`]: { ...RENAME, at: ahead },
            });
            await inOrder(db).get();
            await db.disableNetwork();
            const queued = [6, 7, 8].map((n) => rename(db, n, `n${String(n)}`));
            const cached = await inOrder(db).get({ source: "cache" });
            expect(numbers(cached)).toEqual([1, 5, 6, 7, 8]);
            expect(cached.docs.map((d) => d.metadata.hasPendingWrites).indexOf(true)).toBe(2);
            await db.enableNetwork();
            await Promise.all(queued);
        });

        test("two blind renames: the later one wins, and its writer finds the other name in the other log", async () => {
            const db = phone();
            await db.doc(itemDoc("shared")).get();
            await db.disableNetwork();
            const blind = rename(db, 3, "Skimmed milk");
            await write(ALICE, RENAMED)(c(ALICE).verified);
            await db.enableNetwork();
            await blind;
            expect(await stored(itemDoc("shared"))).toMatchObject({ name: "Skimmed milk" });
            const mine = await entries(db).doc(cid(3)).get();
            const until: unknown = mine.get("at");
            const window = entries(db, ALICE).where("at", ">", at(5)).where("at", "<=", until);
            expect((await window.get()).docs.map((d) => d.data())).toMatchObject([RENAME]);
        });
    });
});
