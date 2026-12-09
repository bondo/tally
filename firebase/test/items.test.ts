import {
    assertFails,
    assertSucceeds,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";

// M2-09 (PLAN 3.1 Items, Delete list, items; M2 plan L1): items follow their list. Its creator,
// or a member of its live sharedWith household (the people of Update list), reads, creates,
// updates and deletes them; a name of 1-200 code points, have a bool, years only in COLLECTION
// lists, whole numbers from 1900 to the request's year + 50; createdAt <= request.time on create,
// updatedAt the request time and updatedBy the caller on every write; createdBy and createdAt never
// change. Counted writes are M2-10's, the deleting flag M2-11's, Undo create and anonymise M2-12's.
// Each test seeds its world with rules off; every allow test goes through h.verifiedOnly.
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
const itemDoc = (lid: string, iid = "i1"): string => `lists/${lid}/items/${iid}`;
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
const create = (db: h.Db, lid: string, data: Fields): Promise<void> =>
    db.doc(itemDoc(lid, "i2")).set(data);
const update = (db: h.Db, lid: string, data: Fields): Promise<void> =>
    db.doc(itemDoc(lid)).update(data);
const remove = (db: h.Db, lid: string): Promise<void> => db.doc(itemDoc(lid)).delete();

async function seed(docs: Record<string, Fields>): Promise<void> {
    await env.withSecurityRulesDisabled(async (admin) => {
        for (const [p, data] of Object.entries(docs)) await admin.firestore().doc(p).set(data);
    });
}

beforeAll(async () => {
    env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules: h.RULES } });
    for (const uid of [ALICE, BOB, CAROL, EVE, RITA, DAN, TOM])
        clients.set(uid, h.connect(env, uid));
});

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
    const ITEMISH = changed(CAROL, { name: "Food", have: true });
    const shared = (db: h.Db) => db.doc(listDoc("aliceShared"));
    const TRAP: [string, Fields | null][] = [
        ["delete of the list doc", null],
        ["write of an item's fields to the list doc", ITEMISH],
    ];
    // The task's list-doc keys with an item's fields: Update list's shapes deny them, and under the
    // trap the item update's hasOnly does too (the control below asserts both).
    const KEYS: [string, Fields][] = [
        ["change of createdBy", { ...ITEMISH, createdBy: CAROL }],
        ["change of sharedWith", { ...ITEMISH, sharedWith: null }],
        ["change of kind", { ...ITEMISH, kind: "PLAIN" }],
    ];
    const write = (db: h.Db, data: Fields | null): Promise<void> =>
        data === null ? shared(db).delete() : shared(db).update(data);

    test.each([...TRAP, ...KEYS])("denied: a member's %s", async (_what, data) => {
        await assertFails(write(c(CAROL).verified, data));
    });

    // The control: the trap allows exactly the TRAP writes, so their deny tests are not vacuous.
    test("allowed under rules whose item match is /lists/{lid}/{document=**}", async () => {
        const trapped = h.RULES.replace("match /items/{iid} {", "match /{document=**} {");
        expect(trapped).not.toBe(h.RULES);
        const projectId = `${h.PROJECT}-trap`;
        const trap = await initializeTestEnvironment({ projectId, firestore: { rules: trapped } });
        try {
            await trap.withSecurityRulesDisabled(async (admin) => {
                await admin.firestore().doc(`households/${HOME}`).set(household(BOB, false));
                await admin.firestore().doc(member(HOME, CAROL)).set(membership("member"));
                await shared(admin.firestore()).set(LISTS.aliceShared ?? {});
            });
            const db = trap.authenticatedContext(CAROL, { email_verified: true }).firestore();
            for (const [, data] of KEYS) await assertFails(write(db, data));
            await assertSucceeds(write(db, ITEMISH));
            await assertSucceeds(write(db, null));
        } finally {
            await trap.cleanup();
        }
    });
});
