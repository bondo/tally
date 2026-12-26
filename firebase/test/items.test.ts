import {
    assertFails,
    assertSucceeds,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";
import { commit as restCommit, token, type Rest, type Write } from "./rest";

// M2-09 (PLAN 3.1 Items, Delete list, items; M2 plan L1): items follow their list. Its creator,
// or a member of its live sharedWith household (the people of Update list), reads, creates,
// updates and deletes them; a name of 1-200 code points, have a bool, years only in COLLECTION
// lists, whole numbers from 1900 to the request's year + 50; createdAt <= request.time on create,
// updatedAt the request time and updatedBy the caller on every write; createdBy and createdAt never
// change. M2-10 (M2 plan L2, L8, #207): every create, delete and change of have is a counted batch,
// the item write plus a list update that moves the counts by exactly that change and names the item
// as countedItem; the 2,001st item is denied. The deleting flag is M2-11's, Undo create and
// anonymise M2-12's. Each test seeds its world with rules off; every allow test goes through
// h.verifiedOnly.
// trace: M2-09 ITEM-01.1 ITEM-01.2 ITEM-04.1 VIS-03.1
type Fields = Record<string, unknown>;
type Clients = Record<h.Client, h.Db>;
let env: RulesTestEnvironment;
const clients = new Map<string, Clients>();
const c = (uid: string): Clients => {
    const found = clients.get(uid);
    if (found === undefined) throw new Error(`no clients for ${uid}`);
    return found;
};

// Alice and carol are plain members of HOME, bob its owner; eve owns AWAY; rita was removed from
// HOME (no member doc); dan is a tombstone member (his member doc still in TOMB after the soft
// delete), tom TOMB's owner (his cleaned up); nobody knows zed.
const [ALICE, BOB, CAROL, EVE] = [h.UID, "bob", "carol", "eve"];
const [RITA, DAN, TOM, ZED] = ["rita", "dan", "tom", "zed"];
const [HOME, AWAY, TOMB] = ["household00000000001", "household00000000002", "household00000000003"];
const T0 = new Date(0);
const NOW = firebase.firestore.FieldValue.serverTimestamp();
const MAX_YEAR = new Date().getUTCFullYear() + 50; // request.time.year() + 50: the emulator's clock
const TWO_HUNDRED = "a".repeat(200);
const NON_BMP = "\u{1F3E0}".repeat(200); // 200 code points, 400 UTF-16 units
const member = (hid: string, uid: string): string => `households/${hid}/members/${uid}`;
const household = (ownerUid: string, deleted: boolean): Fields => ({
    ...{ name: deleted ? "" : "Home", createdBy: ownerUid, createdAt: T0, ownerUid, deleted },
});
const membership = (role: string): Fields => ({ role, displayName: "Name", joinedAt: T0 });
const list = (createdBy: string, sharedWith: string | null, kind = "PLAIN"): Fields => ({
    ...{ kind, name: "List", createdBy, sharedWith, schemaVersion: 1 },
    ...{ createdAt: T0, updatedAt: T0, itemCount: 1, haveCount: 0 },
});
const LISTS: Record<string, Fields> = {
    alicePrivate: list(ALICE, null),
    aliceShared: list(ALICE, HOME, "COLLECTION"),
    alicePlainShared: list(ALICE, HOME),
    eveShared: list(EVE, AWAY),
    tomShared: list(TOM, TOMB), // not yet unshared after the soft delete
};
const listDoc = (lid: string): string => `lists/${lid}`;
// The path of the item a test calls `iid`; of an id as it is (rawItem).
const itemDoc = (lid: string, iid = "i1"): string => rawItem(lid, h.itemId(iid));
const rawItem = (lid: string, id: string): string => `lists/${lid}/items/${id}`;
// A new item as the app creates it, by `uid`; a stored one, added by alice earlier.
const created = (uid = ALICE): Fields => ({
    ...{ name: "Bread", have: false, createdBy: uid, createdAt: NOW },
    ...{ updatedAt: NOW, updatedBy: uid },
});
const STORED: Fields = { ...created(), name: "Milk", createdAt: T0, updatedAt: T0 };
const changed = (uid: string, d: Fields): Fields => ({ ...d, updatedAt: NOW, updatedBy: uid });
const TICK = (uid: string): Fields => changed(uid, { have: true });
const without = (fields: Fields, key: string): Fields =>
    Object.fromEntries(Object.entries(fields).filter(([k]) => k !== key));
// The list update of a counted write (L2): the counts by `items` and `haves`, the item named.
const counter = (iid: string, items: number, haves: number): Fields => ({
    itemCount: firebase.firestore.FieldValue.increment(items),
    haveCount: firebase.firestore.FieldValue.increment(haves),
    ...{ countedItem: h.itemId(iid), updatedAt: NOW },
});
type ItemWrite = [iid: string, data: Fields | null, op?: "set"]; // null: a delete; else an update
// One batch: item writes in `lid`, then the list update `list` unless it is null.
async function commit(db: h.Db, lid: string, writes: ItemWrite[], list: Fields | null) {
    const batch = db.batch();
    for (const [iid, data, op] of writes) {
        const doc = db.doc(itemDoc(lid, iid));
        if (data === null) batch.delete(doc);
        else if (op === "set") batch.set(doc, data);
        else batch.update(doc, data);
    }
    if (list !== null) batch.update(db.doc(listDoc(lid)), list);
    await batch.commit();
}
// The app's counted batches (L2) on the seeded item i1 (have false) and a new i2; an update that
// leaves have as it is writes no list.
const create = (db: h.Db, lid: string, data: Fields): Promise<void> =>
    commit(db, lid, [["i2", data, "set"]], counter("i2", 1, data.have === true ? 1 : 0));
const update = (db: h.Db, lid: string, data: Fields): Promise<void> =>
    commit(db, lid, [["i1", data]], "have" in data ? counter("i1", 0, data.have ? 1 : -1) : null);
const remove = (db: h.Db, lid: string): Promise<void> =>
    commit(db, lid, [["i1", null]], counter("i1", -1, 0));

async function seed(docs: Record<string, Fields>): Promise<void> {
    await env.withSecurityRulesDisabled(async (admin) => {
        for (const [p, data] of Object.entries(docs)) await admin.firestore().doc(p).set(data);
    });
}

beforeAll(async () => {
    env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules: h.RULES } });
    for (const uid of [ALICE, BOB, CAROL, EVE, RITA, DAN, TOM])
        clients.set(uid, h.connect(env, uid));
}, h.SETUP_TIMEOUT);

afterAll(async () => {
    await env.cleanup();
});

beforeEach(async () => {
    await env.clearFirestore();
    await seed({
        [`households/${HOME}`]: household(BOB, false),
        [`households/${AWAY}`]: household(EVE, false),
        [`households/${TOMB}`]: household(TOM, true),
        [member(HOME, BOB)]: membership("owner"),
        [member(HOME, ALICE)]: membership("member"),
        [member(HOME, CAROL)]: membership("member"),
        [member(AWAY, EVE)]: membership("owner"),
        [member(TOMB, DAN)]: membership("member"),
        ...Object.fromEntries(Object.entries(LISTS).map(([lid, l]) => [listDoc(lid), l])),
        ...Object.fromEntries(Object.keys(LISTS).map((lid) => [itemDoc(lid), STORED])),
    });
});

// The people of Update list: the creator of a private list, a plain member and the household's
// owner. Everyone else is denied by the caller check alone (each write one a member may make).
const PEOPLE: [string, string, string][] = [
    ["the creator", ALICE, "alicePrivate"],
    ["a plain member", CAROL, "aliceShared"],
    ["the household's owner", BOB, "aliceShared"],
];
const OTHERS: [string, string, string][] = [
    ["a non-member", EVE, "aliceShared"],
    ["a removed member", RITA, "aliceShared"],
    ["a member of the creator's household, of a private list", CAROL, "alicePrivate"],
    ["a member of another household", ALICE, "eveShared"],
];
const items = (lid: string) => (db: h.Db) => db.collection(`lists/${lid}/items`).get();
const mine = (data: Fields): Fields => ({ ...created(CAROL), ...data }); // carol's, in aliceShared

describe("Read items: they follow their list", () => {
    test.each(PEOPLE)("verified only: %s gets and queries them", async (_what, uid, lid) => {
        await h.verifiedOnly(c(uid), (db) => db.doc(itemDoc(lid)).get());
        await h.verifiedOnly(c(uid), items(lid));
    });

    test.each(OTHERS)("denied: the get and the query by %s", async (_what, uid, lid) => {
        await assertFails(c(uid).verified.doc(itemDoc(lid)).get());
        await assertFails(items(lid)(c(uid).verified));
    });

    test("denied: in a list that does not exist; a collection-group query", async () => {
        await seed({ [itemDoc("gone")]: STORED });
        await assertFails(c(ALICE).verified.doc(itemDoc("gone")).get());
        await assertFails(items("gone")(c(ALICE).verified));
        await assertFails(create(c(ALICE).verified, "gone", created()));
        await assertFails(c(ALICE).verified.collectionGroup("items").get());
    });
});

describe("Create item", () => {
    test.each(PEOPLE)("verified only: %s adds an item", async (_what, uid, lid) => {
        await h.verifiedOnly(c(uid), (db) => create(db, lid, created(uid)));
    });

    // L1, OQ-6, OQ-19, OQ-37: the bounds, in alice's shared collection.
    test.each<[string, Fields]>([
        ["a name of exactly 200 characters", { name: TWO_HUNDRED }],
        ["a name of 200 non-BMP code points", { name: NON_BMP }],
        ["have true", { have: true }],
        ["a createdAt before the request (an Undo)", { createdAt: T0 }],
        ["both years at 1900", { releaseYear: 1900, reReleaseYear: 1900 }],
        ["both years at year + 50", { releaseYear: MAX_YEAR, reReleaseYear: MAX_YEAR }],
        ["a re-release year alone", { reReleaseYear: 2001 }],
        ["a re-release before the release", { releaseYear: 2001, reReleaseYear: 1999 }],
    ])("verified only: an item with %s", async (_what, data) => {
        await h.verifiedOnly(c(CAROL), (db) => create(db, "aliceShared", mine(data)));
    });

    test.each(Object.keys(created()))("denied: an item without %s", async (key) => {
        await assertFails(create(c(CAROL).verified, "aliceShared", without(created(CAROL), key)));
    });

    // PLAN 3.1 field validation (P4, P5, L1, OQ-6, OQ-19, OQ-37).
    test.each<[string, Fields]>([
        ["an unknown key", { color: "red" }],
        ["createdBy a uid nobody knows", { createdBy: ZED }],
        ["updatedBy another uid", { updatedBy: BOB }],
        ["updatedBy null", { updatedBy: null }],
        ["a createdAt after the request", { createdAt: new Date(Date.now() + 3_600_000) }],
        ["a createdAt that is no timestamp", { createdAt: "1970-01-01" }],
        ["updatedAt not the request time", { updatedAt: T0 }],
        ["a name of 201 characters", { name: `${TWO_HUNDRED}a` }],
        ["a name of 201 non-BMP code points", { name: `${NON_BMP}\u{1F3E0}` }],
        ["an empty name", { name: "" }],
        ["a name of spaces only", { name: "   " }],
        ["a name of Unicode spaces only", { name: " \u3000" }],
        ["a name of control characters only", { name: "\u0001\u0085" }],
        ["a name that is no string", { name: 42 }],
        ["have that is no bool", { have: "yes" }],
        ["a release year of 1899", { releaseYear: 1899 }],
        ["a re-release year of 1899", { reReleaseYear: 1899 }],
        ["a release year after year + 50", { releaseYear: MAX_YEAR + 1 }],
        ["a re-release year after year + 50", { reReleaseYear: MAX_YEAR + 1 }],
        ["a year that is no whole number", { releaseYear: 1999.5 }],
        ["a year that is a string", { releaseYear: "1999" }],
        ["a year null", { releaseYear: null }],
    ])("denied: an item with %s", async (_what, data) => {
        await assertFails(create(c(CAROL).verified, "aliceShared", mine(data)));
    });

    // Years only in COLLECTION lists: the same item is allowed in alice's shared collection.
    test.each(["releaseYear", "reReleaseYear"])("denied: a %s in a plain list", async (key) => {
        await assertFails(create(c(CAROL).verified, "alicePlainShared", mine({ [key]: 1999 })));
        await h.verifiedOnly(c(CAROL), (db) => create(db, "aliceShared", mine({ [key]: 1999 })));
    });

    test.each(OTHERS)("denied: an item added by %s", async (_what, uid, lid) => {
        await assertFails(create(c(uid).verified, lid, created(uid)));
    });

    // P3, #996: the id is a Firestore auto-id, as the app's add and its Undo write it (a createdAt
    // before the request). Each batch is counted for that id, so the id alone denies.
    // trace: M2-146 ITEM-01.1 ITEM-03.1
    const AUTO = "Vt7KpX3sNy5HdJ1wGe9A";
    const createAt = (id: string, data: Fields) => async (db: h.Db) => {
        const batch = db.batch().set(db.doc(rawItem("aliceShared", id)), data);
        const count = { ...counter("", 1, 0), countedItem: id };
        await batch.update(db.doc(listDoc("aliceShared")), count).commit();
    };
    test.each<[string, Fields]>([
        ["an add", {}],
        ["an Undo", { createdAt: T0, createdBy: ALICE }],
    ])("verified only: %s under an auto-id", async (_what, data) => {
        for (const id of [AUTO, c(CAROL).verified.collection("lists").doc().id])
            await h.verifiedOnly(c(CAROL), createAt(id, mine(data)));
    });

    test.each<[string, string]>([
        ["1 character", "a"],
        ["19 characters", AUTO.slice(1)],
        ["21 characters", `${AUTO}a`],
        ["1,500 bytes", "a".repeat(1500)],
        ...["_", "-", ".", "*", " ", "\n", "\u00e6"].map((ch): [string, string] => [
            `20 characters, one of them ${JSON.stringify(ch)}`,
            `${AUTO.slice(1)}${ch}`,
        ]),
        ["an auto-id and a newline", `${AUTO}\n`],
    ])("denied: an add and an Undo under an id of %s", async (_what, id) => {
        await assertFails(createAt(id, mine({}))(c(CAROL).verified));
        await assertFails(createAt(id, mine({ createdAt: T0 }))(c(CAROL).verified));
    });

    // Only the create checks the id: an item already stored under another one stays editable.
    test("verified only: a tick, a rename and a delete of an item stored under a short id", async () => {
        const path = rawItem("aliceShared", "i1");
        const count = (haves: number, items = 0): Fields => ({
            ...counter("", items, haves),
            countedItem: "i1",
        });
        const send = (write: Fields | null, list: Fields | null) => async (db: h.Db) => {
            const batch = db.batch();
            if (write === null) batch.delete(db.doc(path));
            else batch.update(db.doc(path), write);
            if (list !== null) batch.update(db.doc(listDoc("aliceShared")), list);
            await batch.commit();
        };
        await seed({ [path]: STORED });
        await h.verifiedOnly(c(CAROL), send(TICK(CAROL), count(1)));
        await h.verifiedOnly(c(CAROL), send(changed(CAROL, { name: "Oat milk" }), null));
        await h.verifiedOnly(c(CAROL), send(null, count(-1, -1)));
    });
});

describe("Update item", () => {
    test.each(PEOPLE)("verified only: %s ticks and renames", async (_what, uid, lid) => {
        await h.verifiedOnly(c(uid), (db) => update(db, lid, TICK(uid)));
        await h.verifiedOnly(c(uid), (db) => update(db, lid, changed(uid, { name: TWO_HUNDRED })));
    });

    // A year is cleared by removing its key.
    test("verified only: both years set, then one cleared", async () => {
        const years = changed(CAROL, { releaseYear: 1900, reReleaseYear: MAX_YEAR });
        const cleared = changed(CAROL, { releaseYear: firebase.firestore.FieldValue.delete() });
        await h.verifiedOnly(c(CAROL), (db) => update(db, "aliceShared", years));
        await h.verifiedOnly(c(CAROL), (db) => update(db, "aliceShared", cleared));
    });

    test("verified only: a tick of an item stored with createdBy and updatedBy null", async () => {
        await seed({ [itemDoc("aliceShared")]: { ...STORED, createdBy: null, updatedBy: null } });
        await h.verifiedOnly(c(CAROL), (db) => update(db, "aliceShared", TICK(CAROL)));
    });

    test.each<[string, Fields]>([
        ["createdBy changed", changed(CAROL, { createdBy: CAROL })],
        ["createdBy to null with a change", changed(CAROL, { createdBy: null })],
        ["createdAt changed", changed(CAROL, { createdAt: NOW })],
        ["an unknown key", changed(CAROL, { color: "red" })],
        ["no updatedAt", { have: true, updatedBy: CAROL }],
        ["updatedAt not the request time", { have: true, updatedAt: T0, updatedBy: CAROL }],
        ["updatedBy left as alice's", { have: true, updatedAt: NOW }],
        ["updatedBy another uid", { have: true, updatedAt: NOW, updatedBy: BOB }],
        ["updatedBy null", { have: true, updatedAt: NOW, updatedBy: null }],
        ["a name of 201 characters", changed(CAROL, { name: `${TWO_HUNDRED}a` })],
        ["a name of 201 non-BMP code points", changed(CAROL, { name: `${NON_BMP}\u{1F3E0}` })],
        ["a name of spaces only", changed(CAROL, { name: "   " })],
        ["a name of Unicode spaces only", changed(CAROL, { name: " \u3000" })],
        ["have that is no bool", changed(CAROL, { have: "yes" })],
        ["a release year of 1899", changed(CAROL, { releaseYear: 1899 })],
        ["a re-release year after year + 50", changed(CAROL, { reReleaseYear: MAX_YEAR + 1 })],
        ["a year that is no whole number", changed(CAROL, { releaseYear: 1999.5 })],
    ])("denied: an update with %s", async (_what, data) => {
        await assertFails(update(c(CAROL).verified, "aliceShared", data));
    });

    test.each(["releaseYear", "reReleaseYear"])("denied: a %s set in a plain list", async (key) => {
        const year = changed(CAROL, { [key]: 1999 });
        await assertFails(update(c(CAROL).verified, "alicePlainShared", year));
        await h.verifiedOnly(c(CAROL), (db) => update(db, "aliceShared", year));
    });

    test.each(OTHERS)("denied: a tick and a rename by %s", async (_what, uid, lid) => {
        await assertFails(update(c(uid).verified, lid, TICK(uid)));
        await assertFails(update(c(uid).verified, lid, changed(uid, { name: "Mine" })));
    });
});

describe("Delete item", () => {
    test.each(PEOPLE)("verified only: %s deletes an item", async (_what, uid, lid) => {
        await h.verifiedOnly(c(uid), (db) => remove(db, lid));
    });

    test.each(OTHERS)("denied: the delete by %s", async (_what, uid, lid) => {
        await assertFails(remove(c(uid).verified, lid));
    });
});

// M2-10 (PLAN 3.1 Items, Update list shape 3; M2 plan L2, L8; #207): carol, a member, in alice's
// shared collection, whose i1 (and i0 in the deny rows) is stored with have false.
describe("Counted writes", () => {
    const LID = "aliceShared";
    const send = (writes: ItemWrite[], list: Fields | null) => (db: h.Db) =>
        commit(db, LID, writes, list);
    const set = (iid: string, data: Fields = created(CAROL)): ItemWrite => [iid, data, "set"];
    const HAD: Fields = { ...STORED, have: true };
    const [ADD, ADD3] = [set("i2"), set("i3")];
    const ADD_HAD = set("i2", mine({ have: true }));
    const TICKED: ItemWrite = ["i1", TICK(CAROL)];
    const UNTICKED: ItemWrite = ["i1", changed(CAROL, { have: false })];
    const RENAMED: ItemWrite = ["i1", changed(CAROL, { name: "Oat milk" })];
    const GONE: ItemWrite = ["i1", null];
    const [CREATE, TICK1, DELETE] = [
        counter("i2", 1, 0),
        counter("i1", 0, 1),
        counter("i1", -1, 0),
    ];
    const counts = (itemCount: number, haveCount: number, iid = "i1"): Fields => ({
        ...{ itemCount, haveCount, countedItem: h.itemId(iid), updatedAt: NOW },
    });
    const listWith = (fields: Fields): Fields => ({ ...LISTS.aliceShared, ...fields });

    test.each<[string, Record<string, Fields>, ItemWrite[], Fields]>([
        ["a create of a had item", {}, [ADD_HAD], counter("i2", 1, 1)],
        ["an untick", { [itemDoc(LID)]: HAD }, [UNTICKED], counter("i1", 0, -1)],
        ["a delete of a had item", { [itemDoc(LID)]: HAD }, [GONE], counter("i1", -1, -1)],
        ["the counts written as values", {}, [TICKED], counts(1, 1)],
        ["the 2,000th item", { [listDoc(LID)]: listWith({ itemCount: 1999 }) }, [ADD], CREATE],
    ])("verified only: %s", async (_what, docs, writes, list) => {
        await seed(docs);
        await h.verifiedOnly(c(CAROL), send(writes, list));
    });

    test("denied: the 2,001st item", async () => {
        await seed({ [listDoc(LID)]: listWith({ itemCount: 2000 }) });
        await assertFails(send([ADD], CREATE)(c(CAROL).verified));
    });

    // The #207 cases: the same counted batch again, as a second phone sends it offline.
    test.each<[string, ItemWrite[], Fields]>([
        ["tick", [TICKED], TICK1],
        ["delete", [GONE], DELETE],
    ])("denied: a second %s of the same item", async (_what, writes, list) => {
        await assertSucceeds(send(writes, list)(c(CAROL).verified));
        await assertFails(send(writes, list)(c(CAROL).verified));
    });

    // The list already names the item (its last counted write), so only the item write's counts
    // deny these; i1 is stored as had (R1-01).
    test.each<[string, Fields, ItemWrite]>([
        [
            "an untick of the item last ticked",
            { haveCount: 1, countedItem: h.itemId("i1") },
            UNTICKED,
        ],
        ["a create of the item last deleted", { countedItem: h.itemId("i5") }, set("i5")],
        ["a delete of the item last created", { itemCount: 2, countedItem: h.itemId("i1") }, GONE],
    ])("denied without the list update: %s", async (_what, list, write) => {
        await seed({ [listDoc(LID)]: listWith(list), [itemDoc(LID)]: HAD });
        await assertFails(send([write], null)(c(CAROL).verified));
    });

    test.each<[string, ItemWrite[], Fields | null]>([
        ["a create without the list update", [ADD], null],
        ["a tick without the list update", [TICKED], null],
        ["a delete without the list update", [GONE], null],
        ["a count change with no item change", [], TICK1],
        ["a list update that counts nothing", [], counter("i1", 0, 0)], // R4-01
        ["a count change with a rename of its item", [RENAMED], TICK1],
        // The counter write's own guards: a create's count of an item that exists before the
        // batch, a delete's of one that exists after it (#207).
        ["a create's count naming a stored item", [], counter("i1", 1, 0)],
        ["a create's count with a rename of the item it names", [RENAMED], counter("i1", 1, 0)],
        ["a delete's count naming a stored item", [], DELETE],
        ["a delete's count with a rename of the item it names", [RENAMED], DELETE],
        ["a delete of a missing item", [["i9", null]], counter("i9", -1, 0)],
        // Only the counter write's read of the missing item denies these two (R3-01).
        ["a create's count naming a missing item it does not create", [], counter("i9", 1, 0)],
        ["a delete's count naming a missing item without its delete", [], counter("i9", -1, 0)],
        ["a create counted by 2", [ADD], counter("i2", 2, 0)],
        ["a create of a had item not counted as had", [ADD_HAD], CREATE],
        ["a create counted as had", [ADD], counter("i2", 1, 1)],
        ["a tick counted by 2", [TICKED], counter("i1", 0, 2)],
        ["a tick counted as a create", [TICKED], counter("i1", 1, 1)],
        ["a tick counted down", [TICKED], counter("i1", 0, -1)],
        ["a delete counted by 2", [GONE], counter("i1", -2, 0)],
        ["a delete not counted", [GONE], counter("i1", 0, 0)],
        ["a create that names another item", [ADD], counter("i1", 1, 0)],
        ["a create whose countedItem is no string", [ADD], { ...CREATE, countedItem: 2 }],
        ["two creates with one count", [ADD, ADD3], CREATE],
        ["two creates counted by 2", [ADD, ADD3], counter("i2", 2, 0)],
        ["two ticks with one count", [TICKED, ["i0", TICK(CAROL)]], TICK1],
        ["two deletes with one count", [GONE, ["i0", null]], DELETE],
        ["a create and a delete, counted as no change", [ADD, GONE], counter("i2", 0, 0)],
        ["a name change inside a counted flip", [["i1", { ...TICK(CAROL), name: "Oat" }]], TICK1],
        [
            "a year change inside a counted flip",
            [["i1", { ...TICK(CAROL), releaseYear: 1999 }]],
            TICK1,
        ],
        ["a rename of the list with the count", [TICKED], { ...TICK1, name: "Fish" }],
        ["the count without updatedAt the request time", [TICKED], { ...TICK1, updatedAt: T0 }],
        ["the count with an updatedBy key", [TICKED], { ...TICK1, updatedBy: CAROL }],
    ])("denied: %s", async (_what, writes, list) => {
        await seed({ [itemDoc(LID, "i0")]: STORED });
        await assertFails(send(writes, list)(c(CAROL).verified));
    });

    // A raised schemaVersion would make the shared list read-only in everyone's app.
    // trace: M2-348
    test("denied: a tick whose count sets schemaVersion too; allowed without it", async () => {
        await assertFails(send([TICKED], { ...TICK1, schemaVersion: 2 })(c(CAROL).verified));
        await h.verifiedOnly(c(CAROL), send([TICKED], TICK1));
    });

    // affectedKeys() takes an int resent as a double of the same value for no change, so the tick's
    // check of its changed keys lets the double through and only the check of the year denies it.
    // trace: M2-348
    test.each(["releaseYear", "reReleaseYear"])(
        "denied: a tick that resends %s as a double; allowed as a whole number",
        async (key) => {
            await seed({ [itemDoc(LID)]: { ...STORED, [key]: 1990 } });
            const tick = (year: Rest[string]): Write[] => [
                {
                    path: itemDoc(LID),
                    fields: {
                        ...{ have: { booleanValue: true }, updatedBy: { stringValue: CAROL } },
                        [key]: year,
                    },
                    now: ["updatedAt"],
                },
                {
                    path: listDoc(LID),
                    fields: {
                        haveCount: { integerValue: "1" },
                        countedItem: { stringValue: h.itemId("i1") },
                    },
                    now: ["updatedAt"],
                },
            ];
            const whole = tick({ integerValue: "1990" });
            expect(await restCommit(env, token(CAROL), tick({ doubleValue: 1990 }))).toBe(403);
            expect(await restCommit(env, token(CAROL, false), whole)).toBe(403);
            expect(await restCommit(env, token(CAROL), whole)).toBe(200);
        },
    );
});

// Dan's member doc is still in TOMB after the soft delete; the same request under a live TOMB is
// allowed, so only LIVE denies it (PLAN 3.1 Update list, the tombstone member).
describe("a tombstone member", () => {
    test.each<[string, (db: h.Db) => Promise<unknown>]>([
        ["get", (db) => db.doc(itemDoc("tomShared")).get()],
        ["query", items("tomShared")],
        ["item create", (db) => create(db, "tomShared", created(DAN))],
        ["tick", (db) => update(db, "tomShared", TICK(DAN))],
        ["rename", (db) => update(db, "tomShared", changed(DAN, { name: "Mine" }))],
        ["item delete", (db) => remove(db, "tomShared")],
    ])("denied: his %s; allowed once the household is live", async (_what, request) => {
        await assertFails(request(c(DAN).verified));
        await seed({ [`households/${TOMB}`]: household(TOM, false) });
        await h.verifiedOnly(c(DAN), request);
    });
});

// PLAN 3.1 Reads (#199): the item rules match /lists/{lid}/items/{iid}, never a bare
// /lists/{lid}/{document=**}, which also matches the list doc, so the item rules would allow
// list-doc writes by a member who may write items.
describe("the #199 trap: list-doc writes by a member who may write items", () => {
    // An uncounted item update (have as stored): the list doc is seeded with have false.
    const ITEMISH = changed(CAROL, { name: "Food", have: false });
    const TRAPPED: Fields = { ...LISTS.aliceShared, have: false };
    const shared = (db: h.Db) => db.doc(listDoc("aliceShared"));
    const TRAP: [string, Fields | null][] = [
        ["write of an item's fields to the list doc", ITEMISH],
    ];
    // The task's list-doc keys with an item's fields: Update list's shapes deny them, and under the
    // trap the item update's hasOnly does too. The list-doc delete as well: under the trap the
    // counted item delete reads the list after the batch (M2-10), and M2-11's flagged one allows
    // it only where its list delete does too. The control below asserts both.
    const KEYS: [string, Fields | null][] = [
        ["change of createdBy", { ...ITEMISH, createdBy: CAROL }],
        ["change of sharedWith", { ...ITEMISH, sharedWith: null }],
        ["change of kind", { ...ITEMISH, kind: "PLAIN" }],
        ["delete of the list doc", null],
    ];
    const write = (db: h.Db, data: Fields | null): Promise<void> =>
        data === null ? shared(db).delete() : shared(db).update(data);

    test.each([...TRAP, ...KEYS])("denied: a member's %s", async (_what, data) => {
        await seed({ [listDoc("aliceShared")]: TRAPPED }); // the control's world
        await assertFails(write(c(CAROL).verified, data));
    });

    // The control: the trap allows exactly the TRAP writes, so their deny tests are not vacuous.
    test(
        "allowed under rules whose item match is /lists/{lid}/{iid=**}",
        async () => {
            const trapped = h.RULES.replace("match /items/{iid} {", "match /{iid=**} {");
            expect(trapped).not.toBe(h.RULES);
            const projectId = `${h.PROJECT}-trap`;
            const trap = await initializeTestEnvironment({
                projectId,
                firestore: { rules: trapped },
            });
            try {
                await trap.withSecurityRulesDisabled(async (admin) => {
                    await admin.firestore().doc(`households/${HOME}`).set(household(BOB, false));
                    await admin.firestore().doc(member(HOME, CAROL)).set(membership("member"));
                    await shared(admin.firestore()).set(TRAPPED);
                });
                const db = trap.authenticatedContext(CAROL, { email_verified: true }).firestore();
                for (const [, data] of KEYS) await assertFails(write(db, data));
                await assertSucceeds(write(db, ITEMISH));
            } finally {
                await trap.cleanup();
            }
        },
        h.SETUP_TIMEOUT,
    );
});
