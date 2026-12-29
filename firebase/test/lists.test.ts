import {
    assertFails,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";

// M2-07 (PLAN 3.1 Create list, Update list shape 1, the list read; M2 plan L1, L3): a list is
// created private (sharedWith null) with counts 0 under a Firestore auto-id; its creator gets it,
// queries it on createdBy == uid and renames it. Sharing and members' access are M2-08's, the
// counter shape M2-10's, the deleting flag and the delete M2-11's. Each test seeds its world with
// rules off; every allow test goes through h.verifiedOnly.
// No test can isolate these: hasAll on create (each key's value has its own check), and the rename's
// kind, createdBy and createdAt (affectedKeys().hasOnly keeps every key but name and updatedAt).
// trace: M2-07 VIS-01.1 VIS-01.2
type Fields = Record<string, unknown>;
type Clients = Record<h.Client, h.Db>;
type Query = firebase.firestore.Query;
let env: RulesTestEnvironment;
let alice: Clients;
let bob: Clients;

const ALICE = h.UID;
const BOB = "bob";
const HOME = "household00000000001";
const NEW = "Kq3ZtW9xLm2RbV7nPc4D"; // a Firestore auto-id: 20 of [A-Za-z0-9] (P3, L3)
const MINE = "Pz8YwV2nQs5TxK1mRc7B"; // alice's private list
const BOBS = "Mx4UvB6tRw9QaZ3nLk2C"; // bob's private list
const T0 = new Date(0);
const NOW = firebase.firestore.FieldValue.serverTimestamp();
const EIGHTY = "a".repeat(80);
const NON_BMP = "\u{1F3E0}".repeat(80); // 80 code points, 160 UTF-16 units
const listDoc = (lid: string): string => `lists/${lid}`;
// A new list as the app creates it (L3): private, counts 0, created and changed now.
const created = (uid = ALICE): Fields => ({
    kind: "PLAIN",
    name: "Groceries",
    createdBy: uid,
    sharedWith: null,
    schemaVersion: 1,
    createdAt: NOW,
    updatedAt: NOW,
    itemCount: 0,
    haveCount: 0,
});
// A stored list: created earlier, with items.
const stored = (uid: string): Fields => ({
    ...created(uid),
    createdAt: T0,
    updatedAt: T0,
    itemCount: 2,
    haveCount: 1,
});
const without = (fields: Fields, key: string): Fields =>
    Object.fromEntries(Object.entries(fields).filter(([k]) => k !== key));

beforeAll(async () => {
    env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules: h.RULES } });
    alice = h.connect(env);
    bob = h.connect(env, BOB);
}, h.SETUP_TIMEOUT);

afterAll(async () => {
    await env.cleanup();
});

// Alice is a member of HOME, which bob owns; each has a private list. No list is shared (M2-08).
beforeEach(async () => {
    await env.clearFirestore();
    const live = { name: "Home", createdBy: BOB, createdAt: T0, ownerUid: BOB, deleted: false };
    await env.withSecurityRulesDisabled(async (admin) => {
        const docs: Record<string, Fields> = {
            [`households/${HOME}`]: live,
            [`households/${HOME}/members/${BOB}`]: {
                role: "owner",
                displayName: "Bob",
                joinedAt: T0,
            },
            [`households/${HOME}/members/${ALICE}`]: {
                role: "member",
                displayName: "Alice",
                joinedAt: T0,
            },
            [`users/${ALICE}`]: { householdId: HOME },
            [listDoc(MINE)]: stored(ALICE),
            [listDoc(BOBS)]: stored(BOB),
        };
        for (const [p, data] of Object.entries(docs)) await admin.firestore().doc(p).set(data);
    });
});

describe("Create list", () => {
    const create = (db: h.Db, data: Fields, lid = NEW): Promise<void> =>
        db.doc(listDoc(lid)).set(data);

    test.each<[string, Fields]>([
        ["a plain list", created()],
        ["a collection", { ...created(), kind: "COLLECTION" }],
        ["a name of exactly 80 characters", { ...created(), name: EIGHTY }],
        ["a name of 80 non-BMP code points", { ...created(), name: NON_BMP }],
    ])("verified only: %s", async (_what, data) => {
        await h.verifiedOnly(alice, (db) => create(db, data));
    });

    // P3 and L3: the id is a Firestore auto-id; the client never picks it.
    test.each<[string, string]>([
        ["19 characters", NEW.slice(1)],
        ["21 characters", `${NEW}a`],
        ...["_", "-", ".", "*"].map((ch): [string, string] => [`a ${ch}`, `${NEW.slice(1)}${ch}`]),
    ])("denied: an id of %s", async (_what, lid) => {
        await assertFails(create(alice.verified, created(), lid));
    });

    // L3 and PLAN 3.1 field validation (P4, L1).
    test.each<[string, Fields]>([
        ["sharedWith set, to her own household", { ...created(), sharedWith: HOME }],
        ["an itemCount above 0", { ...created(), itemCount: 1 }],
        ["a haveCount above 0", { ...created(), haveCount: 1 }],
        ["a negative itemCount", { ...created(), itemCount: -1 }],
        ["a countedItem key", { ...created(), countedItem: "i1" }],
        ["a deleting key", { ...created(), deleting: false }],
        ["an updatedBy key", { ...created(), updatedBy: ALICE }],
        ["an unknown key", { ...created(), color: "red" }],
        ...Object.keys(created()).map((k): [string, Fields] => [`no ${k}`, without(created(), k)]),
        ["createdBy another uid", created(BOB)],
        ["a kind outside the two", { ...created(), kind: "PACKING" }],
        ["a kind in lower case", { ...created(), kind: "plain" }],
        ["a name of 81 characters", { ...created(), name: `${EIGHTY}a` }],
        ["a name of 81 non-BMP code points", { ...created(), name: `${NON_BMP}\u{1F3E0}` }],
        ["an empty name", { ...created(), name: "" }],
        ["a name of spaces only", { ...created(), name: "   " }],
        ["a name of Unicode spaces only", { ...created(), name: " 　" }],
        ["a name of control characters only", { ...created(), name: "\u0001\u0085" }],
        ["a name that is no string", { ...created(), name: 42 }],
        // Whole numbers (PLAN 3.1 field validation, types): the JS SDK sends -0 as a double.
        ["an itemCount of -0, a double", { ...created(), itemCount: -0 }],
        ["a haveCount of -0, a double", { ...created(), haveCount: -0 }],
        ["a schemaVersion of -0, a double", { ...created(), schemaVersion: -0 }],
        ["a schemaVersion that is no whole number", { ...created(), schemaVersion: 1.5 }],
        ["a schemaVersion that is no number", { ...created(), schemaVersion: "1" }],
        ["createdAt not the request time", { ...created(), createdAt: T0 }],
        ["updatedAt not the request time", { ...created(), updatedAt: T0 }],
    ])("denied: a list with %s", async (_what, data) => {
        await assertFails(create(alice.verified, data));
    });
});

describe("Read list: the creator's get and query", () => {
    const lists = (db: h.Db): Query => db.collection("lists");

    test("verified only: the creator gets her private list", async () => {
        await h.verifiedOnly(alice, (db) => db.doc(listDoc(MINE)).get());
    });

    test("verified only: the creator's query on createdBy == uid finds her lists only", async () => {
        const mine = (db: h.Db): Query => lists(db).where("createdBy", "==", ALICE);
        await h.verifiedOnly(alice, (db) => mine(db).get());
        const found = await mine(alice.verified).get();
        expect(found.docs.map((d) => d.id)).toEqual([MINE]);
    });

    test("denied: another user's get of a private list", async () => {
        await assertFails(alice.verified.doc(listDoc(BOBS)).get());
    });

    // Rules are not filters: a query must fix createdBy as the caller.
    test.each<[string, (db: h.Db) => Query]>([
        ["without a filter", lists],
        ["on another filter only", (db) => lists(db).where("kind", "==", "PLAIN")],
        ["on createdBy another user", (db) => lists(db).where("createdBy", "==", BOB)],
        ["on sharedWith null", (db) => lists(db).where("sharedWith", "==", null)],
    ])("denied: a query %s", async (_what, query) => {
        await assertFails(query(alice.verified).get());
    });

    test("denied: a collection-group query on createdBy == uid", async () => {
        const group = alice.verified.collectionGroup("lists").where("createdBy", "==", ALICE);
        await assertFails(group.get());
    });
});

describe("Update list, shape 1: the creator's rename", () => {
    const rename = (db: h.Db, data: Fields, lid = MINE): Promise<void> =>
        db.doc(listDoc(lid)).update(data);

    test.each<[string, string]>([
        ["a name", "Food"],
        ["a name of exactly 80 characters", EIGHTY],
        ["a name of 80 non-BMP code points", NON_BMP],
    ])("verified only: %s", async (_what, name) => {
        await h.verifiedOnly(alice, (db) => rename(db, { name, updatedAt: NOW }));
    });

    test("denied: another user's rename of a private list", async () => {
        await assertFails(rename(bob.verified, { name: "Mine now", updatedAt: NOW }));
    });

    // Each shape is its own clause, with its own updatedAt == request.time.
    test.each<[string, Fields]>([
        ["no updatedAt", { name: "Food" }],
        // A fixed time, never the request time (the clock can be, to the millisecond), and not T0.
        ["updatedAt not the request time", { name: "Food", updatedAt: new Date(1) }],
    ])("denied: a rename with %s", async (_what, data) => {
        await assertFails(rename(alice.verified, data));
    });

    // A rename changes name and updatedAt only: no other shape's key, no unknown key, and kind,
    // createdBy and createdAt never change.
    test.each<[string, Fields]>([
        ["sharedWith (shape 2)", { sharedWith: HOME }],
        ["itemCount (shape 3)", { itemCount: 3 }],
        ["countedItem (shape 3)", { countedItem: "i1" }],
        ["deleting (shape 4)", { deleting: true }],
        ["an added updatedBy key", { updatedBy: ALICE }],
        ["an unknown key", { color: "red" }],
        ["kind changed", { kind: "COLLECTION" }],
        ["createdBy changed", { createdBy: BOB }],
        ["createdAt changed", { createdAt: NOW }],
        ["schemaVersion changed", { schemaVersion: 2 }],
    ])("denied: a rename plus %s", async (_what, data) => {
        await assertFails(rename(alice.verified, { name: "Food", updatedAt: NOW, ...data }));
    });

    // The same keys without a rename: no shape of M2-07 allows them.
    test.each<[string, Fields]>([
        ["kind", { kind: "COLLECTION" }],
        ["createdBy", { createdBy: BOB }],
        ["createdAt", { createdAt: NOW }],
    ])("denied: the creator's change of %s with updatedAt", async (_what, data) => {
        await assertFails(rename(alice.verified, { ...data, updatedAt: NOW }));
    });

    // affectedKeys() takes an int 0 and a double -0 for the same value, so a rename that resends a
    // count or schemaVersion as a double changes no key; the type checks deny it (R2-01, S2-01).
    describe("on a list with counts 0 and schemaVersion 0", () => {
        beforeEach(async () => {
            await env.withSecurityRulesDisabled(async (admin) => {
                const zero = { ...stored(ALICE), itemCount: 0, haveCount: 0, schemaVersion: 0 };
                await admin.firestore().doc(listDoc(MINE)).set(zero);
            });
        });

        test("verified only: a rename", async () => {
            await h.verifiedOnly(alice, (db) => rename(db, { name: "Food", updatedAt: NOW }));
        });

        test.each<[string, Fields]>([
            ["itemCount", { itemCount: -0 }],
            ["haveCount", { haveCount: -0 }],
            ["schemaVersion", { schemaVersion: -0 }],
        ])("denied: a rename plus %s resent as -0, a double", async (_what, data) => {
            await assertFails(rename(alice.verified, { name: "Food", updatedAt: NOW, ...data }));
        });
    });

    test.each<[string, unknown]>([
        ["81 characters", `${EIGHTY}a`],
        ["81 non-BMP code points", `${NON_BMP}\u{1F3E0}`],
        ["nothing (empty)", ""],
        ["spaces only", "   "],
        ["Unicode spaces only", " 　"],
        ["control characters only", "\u0001\u0085"],
        ["no string", 42],
    ])("denied: a rename to a name of %s", async (_what, name) => {
        await assertFails(rename(alice.verified, { name, updatedAt: NOW }));
    });
});
