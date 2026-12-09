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

const ALICE = h.UID; // a plain member of HOME, the creator of most lists
const BOB = "bob"; // HOME's owner
const CAROL = "carol"; // a plain member of HOME
const EVE = "eve"; // AWAY's owner, no member of HOME
const RITA = "rita"; // removed from HOME: no member doc
const DAN = "dan"; // a tombstone member: his member doc still in TOMB after the soft delete
const TOM = "tom"; // TOMB's owner, his member doc cleaned up
const ZED = "zed"; // a uid nobody knows
const HOME = "household00000000001";
const AWAY = "household00000000002";
const TOMB = "household00000000003";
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
// A stored item, added by alice earlier.
const STORED: Fields = {
    ...{ name: "Milk", have: false, createdBy: ALICE, createdAt: T0 },
    ...{ updatedAt: T0, updatedBy: ALICE },
};
// A new item as the app creates it, by `uid`.
const created = (uid = ALICE): Fields => ({
    ...{ name: "Bread", have: false, createdBy: uid, createdAt: NOW },
    ...{ updatedAt: NOW, updatedBy: uid },
});
const changed = (uid: string, data: Fields): Fields => ({
    ...data,
    updatedAt: NOW,
    updatedBy: uid,
});
const TICK = (uid: string): Fields => changed(uid, { have: true });
const without = (fields: Fields, key: string): Fields =>
    Object.fromEntries(Object.entries(fields).filter(([k]) => k !== key));
const create = (db: h.Db, lid: string, data: Fields, iid = "i2"): Promise<void> =>
    db.doc(itemDoc(lid, iid)).set(data);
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

// The people of Update list, for each method: the creator of a private list, a plain member and
// the owner of the list's live household.
const PEOPLE: [string, string, string][] = [
    ["the creator", ALICE, "alicePrivate"],
    ["a plain member", CAROL, "aliceShared"],
    ["the household's owner", BOB, "aliceShared"],
];
// Everyone else: the caller check alone denies them (each write is one a member may make).
const OTHERS: [string, string, string][] = [
    ["a non-member", EVE, "aliceShared"],
    ["a removed member", RITA, "aliceShared"],
    ["a member of the creator's household, of a private list", CAROL, "alicePrivate"],
    ["a member of another household", ALICE, "eveShared"],
];

describe("Read items: they follow their list", () => {
    const items = (lid: string) => (db: h.Db) => db.collection(`lists/${lid}/items`).get();

    test.each(PEOPLE)(
        "verified only: %s gets an item and queries the items",
        async (_w, uid, lid) => {
            await h.verifiedOnly(c(uid), (db) => db.doc(itemDoc(lid)).get());
            await h.verifiedOnly(c(uid), items(lid));
        },
    );

    test.each(OTHERS)("denied: the get and the query by %s", async (_what, uid, lid) => {
        await assertFails(c(uid).verified.doc(itemDoc(lid)).get());
        await assertFails(items(lid)(c(uid).verified));
    });

    test("denied: an item of a list that does not exist", async () => {
        await seed({ [itemDoc("gone")]: STORED });
        await assertFails(c(ALICE).verified.doc(itemDoc("gone")).get());
        await assertFails(items("gone")(c(ALICE).verified));
    });

    test("denied: a collection-group query on the items", async () => {
        await assertFails(c(ALICE).verified.collectionGroup("items").get());
    });
});

describe("Create item", () => {
    test.each(PEOPLE)("verified only: %s adds an item", async (_what, uid, lid) => {
        await h.verifiedOnly(c(uid), (db) => create(db, lid, created(uid)));
    });

    // L1, OQ-6, OQ-19, OQ-37: the bounds a create may hold, in alice's shared collection.
    test.each<[string, Fields]>([
        ["a name of exactly 200 characters", { name: TWO_HUNDRED }],
        ["a name of 200 non-BMP code points", { name: NON_BMP }],
        ["have true", { have: true }],
        ["a createdAt before the request (an Undo)", { createdAt: T0 }],
        ["both years at 1900", { releaseYear: 1900, reReleaseYear: 1900 }],
        [
            "both years at the request's year + 50",
            { releaseYear: MAX_YEAR, reReleaseYear: MAX_YEAR },
        ],
        ["a re-release year alone", { reReleaseYear: 2001 }],
        ["a re-release before the release", { releaseYear: 2001, reReleaseYear: 1999 }],
    ])("verified only: an item with %s", async (_what, data) => {
        await h.verifiedOnly(c(CAROL), (db) =>
            create(db, "aliceShared", { ...created(CAROL), ...data }),
        );
    });

    // PLAN 3.1 field validation (P4, P5, L1, OQ-6, OQ-19, OQ-37).
    test.each<[string, Fields]>([
        ...Object.keys(created()).map((k): [string, Fields] => [`no ${k}`, without(created(), k)]),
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
        ["a name of Unicode spaces only", { name: " 　" }],
        ["a name of control characters only", { name: "\u0001\u0085" }],
        ["a name that is no string", { name: 42 }],
        ["have that is no bool", { have: "yes" }],
        ["a release year of 1899", { releaseYear: 1899 }],
        ["a re-release year of 1899", { reReleaseYear: 1899 }],
        ["a release year after the request's year + 50", { releaseYear: MAX_YEAR + 1 }],
        ["a re-release year after the request's year + 50", { reReleaseYear: MAX_YEAR + 1 }],
        ["a year that is no whole number", { releaseYear: 1999.5 }],
        ["a year of -0, a double", { releaseYear: -0 }],
        ["a year that is a string", { releaseYear: "1999" }],
        ["a year null", { releaseYear: null }],
    ])("denied: an item with %s", async (_what, data) => {
        await assertFails(create(c(CAROL).verified, "aliceShared", { ...created(CAROL), ...data }));
    });

    // Years only in COLLECTION lists; the same years are allowed in alice's shared collection.
    test.each<[string, Fields]>([
        ["a release year", { releaseYear: 1999 }],
        ["a re-release year", { reReleaseYear: 1999 }],
    ])("denied: %s in a plain list", async (_what, data) => {
        const db = c(CAROL).verified;
        await assertFails(create(db, "alicePlainShared", { ...created(CAROL), ...data }));
        await assertSucceeds(create(db, "aliceShared", { ...created(CAROL), ...data }));
    });

    test.each(OTHERS)("denied: an item added by %s", async (_what, uid, lid) => {
        await assertFails(create(c(uid).verified, lid, created(uid)));
    });

    test("denied: an item of a list that does not exist", async () => {
        await assertFails(create(c(ALICE).verified, "gone", created()));
    });
});

describe("Update item", () => {
    test.each(PEOPLE)("verified only: %s ticks, renames and clears", async (_what, uid, lid) => {
        await h.verifiedOnly(c(uid), (db) => update(db, lid, TICK(uid)));
        await h.verifiedOnly(c(uid), (db) => update(db, lid, changed(uid, { name: "Oat milk" })));
        await h.verifiedOnly(c(uid), (db) => update(db, lid, changed(uid, { have: false })));
    });

    test.each<[string, Fields]>([
        ["a name of exactly 200 characters", { name: TWO_HUNDRED }],
        ["a name and have together", { name: "Oat milk", have: true }],
        ["both years set", { releaseYear: 1900, reReleaseYear: MAX_YEAR }],
    ])("verified only: an update of %s", async (_what, data) => {
        await h.verifiedOnly(c(CAROL), (db) => update(db, "aliceShared", changed(CAROL, data)));
    });

    // A year is cleared by removing its key.
    test("verified only: a year cleared", async () => {
        await seed({
            [itemDoc("aliceShared")]: { ...STORED, releaseYear: 1999, reReleaseYear: 2001 },
        });
        const cleared = { releaseYear: firebase.firestore.FieldValue.delete() };
        await h.verifiedOnly(c(CAROL), (db) => update(db, "aliceShared", changed(CAROL, cleared)));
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
        ["a name of spaces only", changed(CAROL, { name: "   " })],
        ["have that is no bool", changed(CAROL, { have: 1 })],
        ["a release year of 1899", changed(CAROL, { releaseYear: 1899 })],
        [
            "a re-release year after the request's year + 50",
            changed(CAROL, { reReleaseYear: MAX_YEAR + 1 }),
        ],
        ["a year that is no whole number", changed(CAROL, { releaseYear: 1999.5 })],
    ])("denied: an update with %s", async (_what, data) => {
        await assertFails(update(c(CAROL).verified, "aliceShared", data));
    });

    test("denied: a year set in a plain list; allowed in a collection", async () => {
        const year = changed(CAROL, { releaseYear: 1999 });
        await assertFails(update(c(CAROL).verified, "alicePlainShared", year));
        await assertSucceeds(update(c(CAROL).verified, "aliceShared", year));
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

// Dan's member doc is still in TOMB after the soft delete; the same write under a live TOMB is
// allowed, so only LIVE denies it (PLAN 3.1 Update list, the tombstone member).
describe("a tombstone member", () => {
    test.each<[string, (db: h.Db) => Promise<unknown>]>([
        ["get", (db) => db.doc(itemDoc("tomShared")).get()],
        ["query", (db) => db.collection("lists/tomShared/items").get()],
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
// /lists/{lid}/{document=**}, which also matches the list doc, so the item rules would allow these
// list-doc writes by a member who may write items.
describe("the #199 trap: list-doc writes only an item rule would allow", () => {
    const ITEMISH = changed(CAROL, { name: "Food", have: true });
    const WRITES: [string, (db: h.Db) => Promise<void>][] = [
        ["a delete of the list doc", (db) => db.doc(listDoc("aliceShared")).delete()],
        [
            "an item's fields on the list doc",
            (db) => db.doc(listDoc("aliceShared")).update(ITEMISH),
        ],
        ...Object.entries<unknown>({ createdBy: CAROL, sharedWith: null, kind: "PLAIN" }).map(
            ([key, value]): [string, (db: h.Db) => Promise<void>] => [
                `${key} changed on the list doc, with an item's fields`,
                (db) => db.doc(listDoc("aliceShared")).update({ ...ITEMISH, [key]: value }),
            ],
        ),
    ];

    test.each(WRITES)("denied: a member's %s", async (_what, write) => {
        await assertFails(write(c(CAROL).verified));
    });

    // The control: under the trap the first two are allowed, so the deny tests above are not vacuous.
    test("allowed under rules whose item match is /lists/{lid}/{document=**}", async () => {
        const nested = "match /items/{iid} {";
        const trapped = h.RULES.replace(nested, "match /{document=**} {");
        expect(trapped).not.toBe(h.RULES);
        const trap = await initializeTestEnvironment({
            projectId: `${h.PROJECT}-trap`,
            firestore: { rules: trapped },
        });
        try {
            await trap.withSecurityRulesDisabled(async (admin) => {
                const docs: Record<string, Fields> = {
                    [`households/${HOME}`]: household(BOB, false),
                    [member(HOME, CAROL)]: membership("member"),
                    [listDoc("aliceShared")]: LISTS.aliceShared ?? {},
                };
                for (const [p, d] of Object.entries(docs)) await admin.firestore().doc(p).set(d);
            });
            const db = trap.authenticatedContext(CAROL, { email_verified: true }).firestore();
            await assertSucceeds(db.doc(listDoc("aliceShared")).update(ITEMISH));
            await assertSucceeds(db.doc(listDoc("aliceShared")).delete());
        } finally {
            await trap.cleanup();
        }
    });
});
