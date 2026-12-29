import {
    assertFails,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";

// M2-08 (PLAN 3.1 Update list shape 2, a member's rename, the list read; VIS-01..04): the creator
// shares her private list with her own live household (M(uid), LIVE) and stops sharing it, always;
// a member of the live sharedWith household gets it, queries it on sharedWith == hid and renames it,
// but never changes sharedWith, createdBy or kind. The owner's unshare in Remove member is M2-14's.
// Each test seeds its world with rules off; every allow test goes through h.verifiedOnly.
// trace: M2-08 VIS-01.3 VIS-02.1 VIS-04.1
type Fields = Record<string, unknown>;
type Clients = Record<h.Client, h.Db>;
type Query = firebase.firestore.Query;
let env: RulesTestEnvironment;
const clients = new Map<string, Clients>();
const c = (uid: string): Clients => {
    const found = clients.get(uid);
    if (found === undefined) throw new Error(`no clients for ${uid}`);
    return found;
};

const ALICE = h.UID; // a plain member of HOME, the creator in most tests
const BOB = "bob"; // HOME's owner
const CAROL = "carol"; // a plain member of HOME
const EVE = "eve"; // AWAY's owner
const RITA = "rita"; // removed from HOME: no member doc, her householdId still HOME
const DAN = "dan"; // a tombstone member: his member doc still in TOMB after the soft delete
const TOM = "tom"; // TOMB's owner, whose cleanup and clear are done: no member doc, householdId null
const HOME = "household00000000001";
const AWAY = "household00000000002";
const TOMB = "household00000000003";
const NUMBERED = 42; // a household whose id reads as a number, with alice's member doc
const T0 = new Date(0);
const NOW = firebase.firestore.FieldValue.serverTimestamp();
const listDoc = (lid: string): string => `lists/${lid}`;
const member = (hid: string, uid: string): string => `households/${hid}/members/${uid}`;
const household = (ownerUid: string, deleted: boolean): Fields => ({
    ...{ name: deleted ? "" : "Home", createdBy: ownerUid, createdAt: T0, ownerUid, deleted },
});
const membership = (role: string): Fields => ({ role, displayName: "Name", joinedAt: T0 });
const list = (createdBy: string, sharedWith: unknown): Fields => ({
    ...{ kind: "PLAIN", name: "List", createdBy, sharedWith, schemaVersion: 1 },
    ...{ createdAt: T0, updatedAt: T0, itemCount: 2, haveCount: 1 },
});
// The lists, by creator and household; the ids sort as the queries return them.
const LISTS: Record<string, Fields> = {
    alicePrivate: list(ALICE, null),
    aliceShared: list(ALICE, HOME),
    aliceAway: list(ALICE, AWAY), // shared while she was in AWAY
    bobShared: list(BOB, HOME),
    ritaShared: list(RITA, HOME), // not yet unshared after her removal
    eveShared: list(EVE, AWAY),
    tomShared: list(TOM, TOMB), // not yet unshared after the soft delete
    danShared: list(DAN, TOMB),
    danPrivate: list(DAN, null),
    eveNumbered: list(EVE, NUMBERED), // a number, which no write can store (P4)
};
const share = (sharedWith: unknown): Fields => ({ sharedWith, updatedAt: NOW });
const RENAME: Fields = { name: "Food", updatedAt: NOW };
const update = (db: h.Db, lid: string, data: Fields): Promise<void> =>
    db.doc(listDoc(lid)).update(data);
const lists = (db: h.Db): Query => db.collection("lists");
const sharedWith = (hid: string) => (db: h.Db) => lists(db).where("sharedWith", "==", hid);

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
        [`households/${String(NUMBERED)}`]: household(EVE, false),
        [member(HOME, BOB)]: membership("owner"),
        [member(HOME, ALICE)]: membership("member"),
        [member(HOME, CAROL)]: membership("member"),
        [member(AWAY, EVE)]: membership("owner"),
        [member(TOMB, DAN)]: membership("member"),
        [member(String(NUMBERED), ALICE)]: membership("member"),
        [`users/${RITA}`]: { householdId: HOME },
        [`users/${DAN}`]: { householdId: TOMB },
        [`users/${TOM}`]: { householdId: null },
        ...Object.fromEntries(Object.entries(LISTS).map(([lid, l]) => [listDoc(lid), l])),
    });
});

describe("Update list, shape 2: the creator shares and stops sharing (VIS-02, VIS-04)", () => {
    test("verified only: she shares her private list with her own household", async () => {
        await h.verifiedOnly(c(ALICE), (db) => update(db, "alicePrivate", share(HOME)));
    });

    // Stop sharing needs no household: also the self-heal after a removal and after the soft delete.
    test.each<[string, string, string]>([
        ["with her live household", ALICE, "aliceShared"],
        ["with the household she was removed from", RITA, "ritaShared"],
        ["with a tombstone", TOM, "tomShared"],
        ["with a household she left", ALICE, "aliceAway"],
    ])("verified only: she stops sharing a list shared %s", async (_what, uid, lid) => {
        await h.verifiedOnly(c(uid), (db) => update(db, lid, share(null)));
    });

    test.each<[string, string, unknown]>([
        ["a household she is no member of", "alicePrivate", AWAY],
        ["a household that does not exist", "alicePrivate", "household00000000009"],
        ["a household id that is no string", "alicePrivate", NUMBERED],
        ["her household, moved from another directly", "aliceAway", HOME],
    ])("denied: a share with %s", async (_what, lid, hid) => {
        await assertFails(update(c(ALICE).verified, lid, share(hid)));
    });

    // Each shape is its own clause, with updatedAt == request.time and only its keys.
    test.each<[string, (hid: string | null) => Fields]>([
        ["no updatedAt", (hid) => ({ sharedWith: hid })],
        // A fixed time, never the request time (the clock can be, to the millisecond), and not T0.
        ["updatedAt not the request time", (hid) => ({ sharedWith: hid, updatedAt: new Date(1) })],
    ])("denied: a share and a stop-share with %s", async (_what, shape) => {
        await assertFails(update(c(ALICE).verified, "alicePrivate", shape(HOME)));
        await assertFails(update(c(ALICE).verified, "aliceShared", shape(null)));
    });

    test.each<[string, Fields]>([
        ["a rename (shape 1)", { name: "Food" }],
        ["itemCount (shape 3)", { itemCount: 3 }],
        ["countedItem (shape 3)", { countedItem: "i1" }],
        ["deleting (shape 4)", { deleting: true }],
        ["an added updatedBy key", { updatedBy: ALICE }],
        ["an unknown key", { color: "red" }],
        ["kind changed", { kind: "COLLECTION" }],
        ["createdBy changed", { createdBy: BOB }],
        ["createdAt changed", { createdAt: NOW }],
    ])("denied: a share and a stop-share plus %s", async (_what, extra) => {
        await assertFails(update(c(ALICE).verified, "alicePrivate", { ...share(HOME), ...extra }));
        await assertFails(update(c(ALICE).verified, "aliceShared", { ...share(null), ...extra }));
    });

    // affectedKeys() takes an int 0 and a double -0 for the same value, so a share that resends a
    // count or schemaVersion as a double changes no other key; the type checks deny it (R1-01).
    describe("on lists with counts 0 and schemaVersion 0", () => {
        const zero = { itemCount: 0, haveCount: 0, schemaVersion: 0 };
        beforeEach(async () => {
            await seed({
                [listDoc("alicePrivate")]: { ...list(ALICE, null), ...zero },
                [listDoc("aliceShared")]: { ...list(ALICE, HOME), ...zero },
            });
        });

        test("verified only: a share and a stop-share", async () => {
            await h.verifiedOnly(c(ALICE), (db) => update(db, "alicePrivate", share(HOME)));
            await h.verifiedOnly(c(ALICE), (db) => update(db, "aliceShared", share(null)));
        });

        test.each(Object.keys(zero))("denied: plus %s resent as -0, a double", async (key) => {
            const db = c(ALICE).verified;
            await assertFails(update(db, "alicePrivate", { ...share(HOME), [key]: -0 }));
            await assertFails(update(db, "aliceShared", { ...share(null), [key]: -0 }));
        });
    });
});

describe("Read list: a member of the live sharedWith household (LIST-01)", () => {
    test.each<[string, string]>([
        ["a plain member", CAROL],
        ["the owner", BOB],
    ])("verified only: %s gets a list shared with the household", async (_what, uid) => {
        await h.verifiedOnly(c(uid), (db) => db.doc(listDoc("aliceShared")).get());
    });

    test("verified only: a member's query on sharedWith == hid finds the household's lists", async () => {
        await h.verifiedOnly(c(CAROL), (db) => sharedWith(HOME)(db).get());
        const found = await sharedWith(HOME)(c(CAROL).verified).get();
        expect(found.docs.map((d) => d.id)).toEqual(["aliceShared", "bobShared", "ritaShared"]);
    });

    test.each<[string, string, string]>([
        ["a non-member", EVE, "aliceShared"],
        ["a removed member", RITA, "bobShared"],
        ["a member of another household", ALICE, "eveShared"],
        ["a tombstone member, his member doc still there", DAN, "tomShared"],
        ["a member of the creator's household, of a private list", CAROL, "alicePrivate"],
        ["a member of a household whose id is a number, not the list's", ALICE, "eveNumbered"],
    ])("denied: the get by %s", async (_what, uid, lid) => {
        await assertFails(c(uid).verified.doc(listDoc(lid)).get());
    });

    // Rules are not filters: the query must fix sharedWith as a live household of the caller's.
    test.each<[string, string, (db: h.Db) => Query]>([
        ["a non-member, on sharedWith == hid", EVE, sharedWith(HOME)],
        ["a removed member, on sharedWith == hid", RITA, sharedWith(HOME)],
        ["a member, on another household", ALICE, sharedWith(AWAY)],
        ["a tombstone member, on sharedWith == hid", DAN, sharedWith(TOMB)],
        ["a member, without a filter", CAROL, lists],
        ["a member, on sharedWith null", CAROL, (db) => lists(db).where("sharedWith", "==", null)],
        [
            "a member, on sharedWith in two households, one not hers",
            CAROL,
            (db) => lists(db).where("sharedWith", "in", [HOME, AWAY]),
        ],
    ])("denied: the query by %s", async (_what, uid, query) => {
        await assertFails(query(c(uid).verified).get());
    });
});

describe("Update list, shape 1: a member's rename (OQ-3)", () => {
    test.each<[string, string]>([
        ["a plain member", CAROL],
        ["the owner", BOB],
    ])("verified only: %s renames a list shared with the household", async (_what, uid) => {
        await h.verifiedOnly(c(uid), (db) => update(db, "aliceShared", RENAME));
    });

    // A member may rename, never stop the share or change its creator, household or kind (OQ-2, OQ-4).
    test.each<[string, Fields]>([
        ["a stop-share", share(null)],
        ["a share with another household", share(AWAY)],
        ["createdBy to herself", { createdBy: CAROL, updatedAt: NOW }],
        ["kind", { kind: "COLLECTION", updatedAt: NOW }],
        ["a rename plus a stop-share", { ...RENAME, sharedWith: null }],
        ["a rename plus createdBy", { ...RENAME, createdBy: CAROL }],
        ["a rename plus kind", { ...RENAME, kind: "COLLECTION" }],
        ["a rename plus an added updatedBy key", { ...RENAME, updatedBy: CAROL }],
        ["a rename without updatedAt", { name: "Food" }],
        ["a rename to a blank name", { name: "   ", updatedAt: NOW }],
    ])("denied: a member's %s", async (_what, data) => {
        await assertFails(update(c(CAROL).verified, "aliceShared", data));
    });

    // Only the creator check denies it: the list is private and the household hers and live.
    test("denied: a member's share of the creator's private list with her own household", async () => {
        await assertFails(update(c(CAROL).verified, "alicePrivate", share(HOME)));
    });

    test.each<[string, string, string]>([
        ["a non-member", EVE, "aliceShared"],
        ["a removed member", RITA, "bobShared"],
        ["a member of another household", ALICE, "eveShared"],
    ])("denied: a rename by %s", async (_what, uid, lid) => {
        await assertFails(update(c(uid).verified, lid, RENAME));
    });
});

// Dan's member doc is still in TOMB after the soft delete; the same write under a live TOMB is
// allowed, so only LIVE denies it.
describe("a tombstone member", () => {
    test.each<[string, string, Fields]>([
        ["rename of a list shared with it", "tomShared", RENAME],
        ["share of his private list with it", "danPrivate", share(TOMB)],
    ])("denied: his %s; allowed once the household is live", async (_what, lid, data) => {
        await assertFails(update(c(DAN).verified, lid, data));
        await seed({ [`households/${TOMB}`]: household(TOM, false) });
        await h.verifiedOnly(c(DAN), (db) => update(db, lid, data));
    });
});

// PLAN 3.1 Delete household (#199): no rule deletes a household doc, so a tombstone's id is never
// created again, and a list still shared with it stays unreadable to all but its creator.
describe("the end-to-end case: delete the tombstone, re-create its id, read a list shared with it", () => {
    function recreate(db: h.Db): Promise<void> {
        const batch = db.batch();
        batch.set(db.doc(`households/${TOMB}`), { ...household(TOM, false), createdAt: NOW });
        batch.set(db.doc(member(TOMB, TOM)), { ...membership("owner"), joinedAt: NOW });
        batch.update(db.doc(`users/${TOM}`), { householdId: TOMB });
        return batch.commit();
    }
    const read = (db: h.Db): Promise<unknown> => db.doc(listDoc("danShared")).get();

    test("denied: the owner's delete, then his re-create of the id, then his get and query", async () => {
        const db = c(TOM).verified;
        await assertFails(db.doc(`households/${TOMB}`).delete());
        await assertFails(recreate(db));
        await assertFails(read(db));
        await assertFails(sharedWith(TOMB)(db).get());
    });

    // The control: with the tombstone deleted (rules off) the same batch and get pass, so the
    // denials above come from the tombstone alone.
    test("verified only: once the tombstone is deleted with rules off, the re-create and the get", async () => {
        await env.withSecurityRulesDisabled(async (admin) => {
            await admin.firestore().doc(`households/${TOMB}`).delete();
        });
        await h.verifiedOnly(c(TOM), recreate);
        await h.verifiedOnly(c(TOM), read);
    });
});
