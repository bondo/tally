import {
    assertFails,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";

// M2-11 (PLAN 3.1 Update list shape 4, Delete list, items; M2 plan L4; #208): a list is deleted in
// two phases. The people of Update list set deleting: true (only it and updatedAt, never back);
// while it is set, item creates, item updates and counted writes are denied, an item delete needs
// no count (also of an item already gone: the rule reads the list, never the item), and only then
// may the list doc be deleted. Each test seeds its world with rules off; every allow test goes
// through h.verifiedOnly.
// trace: M2-11 LIST-04.1
type Fields = Record<string, unknown>;
type Clients = Record<h.Client, h.Db>;
type Request = (db: h.Db) => Promise<unknown>;
let env: RulesTestEnvironment;
const clients = new Map<string, Clients>();
const c = (uid: string): Clients => {
    const found = clients.get(uid);
    if (found === undefined) throw new Error(`no clients for ${uid}`);
    return found;
};

// Alice and carol are plain members of HOME, bob its owner; eve owns AWAY; rita was removed from
// HOME (no member doc); dan is a tombstone member (his member doc still in TOMB after the soft
// delete), tom TOMB's owner (his cleaned up).
const [ALICE, BOB, CAROL, EVE] = [h.UID, "bob", "carol", "eve"];
const [RITA, DAN, TOM] = ["rita", "dan", "tom"];
const [HOME, AWAY, TOMB] = ["household00000000001", "household00000000002", "household00000000003"];
const T0 = new Date(0);
const NOW = firebase.firestore.FieldValue.serverTimestamp();
const member = (hid: string, uid: string): string => `households/${hid}/members/${uid}`;
const household = (ownerUid: string, deleted: boolean): Fields => ({
    ...{ name: deleted ? "" : "Home", createdBy: ownerUid, createdAt: T0, ownerUid, deleted },
});
const membership = (role: string): Fields => ({ role, displayName: "Name", joinedAt: T0 });
const list = (createdBy: string, sharedWith: string | null): Fields => ({
    ...{ kind: "PLAIN", name: "List", createdBy, sharedWith, schemaVersion: 1 },
    ...{ createdAt: T0, updatedAt: T0, itemCount: 2, haveCount: 0 },
});
const LISTS: Record<string, Fields> = {
    alicePrivate: list(ALICE, null),
    aliceShared: list(ALICE, HOME),
    eveShared: list(EVE, AWAY),
    tomShared: list(TOM, TOMB), // not yet unshared after the soft delete
};
const FLAGGED = (lid: string): Fields => ({ ...LISTS[lid], deleting: true });
const listDoc = (lid: string): string => `lists/${lid}`;
const itemDoc = (lid: string, iid: string): string => `lists/${lid}/items/${h.itemId(iid)}`;
const STORED: Fields = {
    ...{ name: "Milk", have: false, createdBy: ALICE, createdAt: T0 },
    ...{ updatedAt: T0, updatedBy: ALICE },
};
// The two items of every list, i1 and i2.
const ITEMS = Object.fromEntries(
    Object.keys(LISTS).flatMap((lid) => ["i1", "i2"].map((iid) => [itemDoc(lid, iid), STORED])),
);

const FLAG: Fields = { deleting: true, updatedAt: NOW };
const flag =
    (lid: string, data: Fields = FLAG): Request =>
    (db) =>
        db.doc(listDoc(lid)).update(data);
// A page of the delete: the items, with no list update.
const page =
    (lid: string, iids = ["i1", "i2"]): Request =>
    async (db) => {
        const batch = db.batch();
        for (const iid of iids) batch.delete(db.doc(itemDoc(lid, iid)));
        await batch.commit();
    };
const drop =
    (lid: string): Request =>
    (db) =>
        db.doc(listDoc(lid)).delete();
// A counted batch of M2-10 (L2) on i1, or a create of i3: the item write and the list update.
const counted =
    (lid: string, item: Fields | null, items: number, haves: number, iid = "i1"): Request =>
    async (db) => {
        const batch = db.batch();
        const doc = db.doc(itemDoc(lid, iid));
        if (item === null) batch.delete(doc);
        else if (iid === "i1") batch.update(doc, item);
        else batch.set(doc, item);
        batch.update(db.doc(listDoc(lid)), {
            itemCount: firebase.firestore.FieldValue.increment(items),
            haveCount: firebase.firestore.FieldValue.increment(haves),
            ...{ countedItem: h.itemId(iid), updatedAt: NOW },
        });
        await batch.commit();
    };

async function seed(docs: Record<string, Fields>): Promise<void> {
    await env.withSecurityRulesDisabled(async (admin) => {
        for (const [p, data] of Object.entries(docs)) await admin.firestore().doc(p).set(data);
    });
}
const flagAll = (): Promise<void> =>
    seed(Object.fromEntries(Object.keys(LISTS).map((lid) => [listDoc(lid), FLAGGED(lid)])));

beforeAll(async () => {
    env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules: h.RULES } });
    for (const uid of [ALICE, BOB, CAROL, EVE, RITA, DAN]) clients.set(uid, h.connect(env, uid));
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
        ...ITEMS,
    });
});

// The people of Update list: the creator of a private list, a plain member and the household's
// owner. Everyone else is denied by the caller check alone.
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

describe("Set the flag (Update list shape 4)", () => {
    test.each(PEOPLE)("verified only: %s flags the list", async (_what, uid, lid) => {
        await h.verifiedOnly(c(uid), flag(lid));
    });

    // It only ever goes one way, so a repeat (another phone, offline) changes only updatedAt: shape 1
    // (a rename to the same name) allows it as well as shape 4.
    test("verified only: the flag again on a flagged list", async () => {
        await flagAll();
        await h.verifiedOnly(c(CAROL), flag("aliceShared"));
    });

    test.each<[string, Fields]>([
        ["a rename (shape 1)", { ...FLAG, name: "Gone" }],
        ["sharedWith (shape 2)", { ...FLAG, sharedWith: null }],
        ["itemCount (shape 3)", { ...FLAG, itemCount: 0 }],
        ["countedItem (shape 3)", { ...FLAG, countedItem: "i1" }],
        ["an added updatedBy key", { ...FLAG, updatedBy: CAROL }],
        ["an unknown key", { ...FLAG, color: "red" }],
        ["kind changed", { ...FLAG, kind: "COLLECTION" }],
        ["createdBy changed", { ...FLAG, createdBy: CAROL }],
        ["createdAt changed", { ...FLAG, createdAt: NOW }],
        ["schemaVersion changed", { ...FLAG, schemaVersion: 2 }],
        ["no updatedAt", { deleting: true }],
        ["updatedAt not the request time", { deleting: true, updatedAt: T0 }],
        ["deleting false", { deleting: false, updatedAt: NOW }],
        ["deleting a string", { deleting: "true", updatedAt: NOW }],
    ])("denied: the flag with %s", async (_what, data) => {
        await assertFails(flag("aliceShared", data)(c(CAROL).verified));
    });

    test.each<[string, Fields]>([
        ["back to false", { deleting: false, updatedAt: NOW }],
        ["removed", { deleting: firebase.firestore.FieldValue.delete(), updatedAt: NOW }],
    ])("denied: the flag of a flagged list %s", async (_what, data) => {
        await flagAll();
        await assertFails(flag("aliceShared", data)(c(ALICE).verified));
    });

    test.each(OTHERS)("denied: the flag by %s", async (_what, uid, lid) => {
        await assertFails(flag(lid)(c(uid).verified));
    });
});

describe("While the flag is set", () => {
    beforeEach(flagAll);

    test.each(PEOPLE)(
        "verified only: %s deletes the items, then the list",
        async (_w, uid, lid) => {
            await h.verifiedOnly(c(uid), page(lid));
            await h.verifiedOnly(c(uid), drop(lid));
        },
    );

    // Two finishers overlap (PLAN 3.1 Delete list): a page that holds an item already deleted.
    test("verified only: a page that holds an item already gone", async () => {
        await h.verifiedOnly(c(CAROL), page("aliceShared", ["i1", "i9"]));
        await h.verifiedOnly(c(CAROL), page("aliceShared", ["i1"]));
    });

    // Allowed although the list is gone after the batch: the rules read the list after the request only
    // on the counted path (R1-01).
    test("verified only: the items and the list in one batch", async () => {
        const all = async (db: h.Db): Promise<void> => {
            const batch = db.batch();
            for (const iid of ["i1", "i2"]) batch.delete(db.doc(itemDoc("aliceShared", iid)));
            await batch.delete(db.doc(listDoc("aliceShared"))).commit();
        };
        await h.verifiedOnly(c(CAROL), all);
    });

    // The list delete before the items are gone: what a modified client can do (M2 plan L4's
    // accepted residual); rules cannot count what is left.
    test("verified only: the list delete with items left", async () => {
        await h.verifiedOnly(c(CAROL), drop("aliceShared"));
    });

    test.each(OTHERS)("denied: an item delete and the list delete by %s", async (_w, uid, lid) => {
        await assertFails(page(lid, ["i1"])(c(uid).verified));
        await assertFails(drop(lid)(c(uid).verified));
    });

    const NEW: Fields = { ...STORED, name: "Bread", createdBy: CAROL, createdAt: NOW };
    const mine = (data: Fields): Fields => ({ ...data, updatedAt: NOW, updatedBy: CAROL });
    test.each<[string, Request]>([
        ["a counted item create", counted("aliceShared", mine(NEW), 1, 0, "i3")],
        ["a counted tick", counted("aliceShared", mine({ have: true }), 0, 1)],
        [
            "an item rename",
            (db) => db.doc(itemDoc("aliceShared", "i1")).update(mine({ name: "Oat" })),
        ],
        ["a counted item delete", counted("aliceShared", null, -1, 0)],
    ])("denied: %s; allowed once the flag is gone", async (_what, request) => {
        await assertFails(request(c(CAROL).verified));
        await seed({ [listDoc("aliceShared")]: { ...LISTS.aliceShared } });
        await h.verifiedOnly(c(CAROL), request);
    });

    // Once the list doc is gone, every step is denied: an item delete reads the list.
    test("denied: an item delete once the list is gone", async () => {
        await env.withSecurityRulesDisabled((admin) =>
            admin.firestore().doc(listDoc("aliceShared")).delete(),
        );
        await assertFails(page("aliceShared", ["i1"])(c(ALICE).verified));
    });
});

describe("Delete list without the flag", () => {
    test.each(PEOPLE)("denied: the list delete by %s", async (_what, uid, lid) => {
        await assertFails(drop(lid)(c(uid).verified));
    });

    // Not even with no items left, or with the flag stored as false (seeded with rules off).
    test.each<[string, Fields]>([
        ["no items", { itemCount: 0 }],
        ["deleting false", { deleting: false }],
    ])("denied: the creator's list delete with %s", async (_what, fields) => {
        await env.clearFirestore();
        await seed({ [listDoc("alicePrivate")]: { ...LISTS.alicePrivate, ...fields } });
        await assertFails(drop("alicePrivate")(c(ALICE).verified));
    });
});

// Dan's member doc is still in TOMB after the soft delete; the same request under a live TOMB is
// allowed, so only LIVE denies it (PLAN 3.1 Update list, the tombstone member).
describe("a tombstone member", () => {
    test.each<[string, boolean, Request]>([
        ["flag", false, flag("tomShared")],
        ["flagged item delete", true, page("tomShared", ["i1"])],
        ["list delete", true, drop("tomShared")],
    ])("denied: his %s; allowed once the household is live", async (_what, flagged, request) => {
        if (flagged) await flagAll();
        await assertFails(request(c(DAN).verified));
        await seed({ [`households/${TOMB}`]: household(TOM, false) });
        await h.verifiedOnly(c(DAN), request);
    });
});
