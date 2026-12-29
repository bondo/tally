import {
    assertFails,
    assertSucceeds,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";

// M2-14, the list parts of HH-05, HH-06 and AUTH-04 (PLAN 3.1 Update list shape 2, Remove member,
// Leave, Delete household, Account deletion; M2 plan L10): the household owner (O(uid)) sets
// sharedWith to null on a list shared with the live household whose creator has no member doc there
// after the batch, in pages of 6 (OQ-5), and nothing else; and each batch order of the list parts
// passes: Remove, the owner's unshare pages, the marker delete; Leave's unshare pages, then the Leave
// batch; the self-heal's unshare before its clear (after a removal, under a tombstone, the owner's
// clear after the cleanup); account deletion's own-list deletes (flag, items, list). Each test seeds
// its world with rules off; every allow test goes through h.verifiedOnly, except the users-doc writes
// alone, which an unverified caller may make (isCaller, AUTH-06).
// trace: M2-14 HH-05.2 HH-06.6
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

// HOME: bob owns it, alice and carol are plain members, rita was removed (no member doc, her
// householdId still HOME, her marker left). AWAY: eve owns it. TOMB, a tombstone: tom owns it (his
// cleanup and clear not yet done, his member doc gone), dan's member doc is still there, fred's gone.
const [ALICE, BOB, CAROL, EVE] = [h.UID, "bob", "carol", "eve"];
const [RITA, DAN, TOM, FRED] = ["rita", "dan", "tom", "fred"];
const [HOME, AWAY, TOMB] = ["household00000000001", "household00000000002", "household00000000003"];
// A live household bob owns whose id reads as a number, which no write can store (P4).
const NUMBERED = 42;
// Six former members of HOME, one list each: a page of the owner's unshare (L10).
const FORMER = ["ann", "ben", "cat", "dag", "eli", "flo"];
const T0 = new Date(0);
const NOW = firebase.firestore.FieldValue.serverTimestamp();
const listDoc = (lid: string): string => `lists/${lid}`;
const itemDoc = (lid: string, iid: string): string => `lists/${lid}/items/${iid}`;
const member = (hid: string, uid: string): string => `households/${hid}/members/${uid}`;
const marker = (hid: string, uid: string): string => `households/${hid}/removed/${uid}`;
const user = (uid: string): string => `users/${uid}`;
const household = (ownerUid: string, deleted: boolean): Fields => ({
    ...{ name: deleted ? "" : "Home", createdBy: ownerUid, createdAt: T0, ownerUid, deleted },
});
const membership = (role: string): Fields => ({ role, displayName: "Name", joinedAt: T0 });
const list = (createdBy: unknown, sharedWith: unknown): Fields => ({
    ...{ kind: "PLAIN", name: "List", createdBy, sharedWith, schemaVersion: 1 },
    ...{ createdAt: T0, updatedAt: T0, itemCount: 2, haveCount: 1 },
});
const LISTS: Record<string, Fields> = {
    alice1: list(ALICE, HOME),
    alice2: list(ALICE, HOME),
    alicePrivate: list(ALICE, null),
    carolShared: list(CAROL, HOME),
    rita1: list(RITA, HOME),
    rita2: list(RITA, HOME),
    ritaPrivate: list(RITA, null),
    danShared: list(DAN, TOMB),
    tomShared: list(TOM, TOMB),
    fredShared: list(FRED, TOMB), // fred was removed before the soft delete, not yet unshared
    // P4 junk no write can store, with no member doc under the id it names.
    ritaNumbered: list(RITA, NUMBERED),
    numberCreator: list(7, HOME),
    nullCreator: list(null, HOME),
    ...Object.fromEntries(FORMER.map((uid) => [uid, list(uid, HOME)])),
};
const ITEM: Fields = {
    ...{ name: "Milk", have: false, createdBy: ALICE, createdAt: T0 },
    ...{ updatedAt: T0, updatedBy: ALICE },
};
const ITEMS = ["i1", "i2", "i3", "i4", "i5"];

const UNSHARE: Fields = { sharedWith: null, updatedAt: NOW };
// One batch: an update of each list with `data`.
const updates =
    (lids: string[], data: Fields = UNSHARE): Request =>
    (db) => {
        const batch = db.batch();
        for (const lid of lids) batch.update(db.doc(listDoc(lid)), data);
        return batch.commit();
    };
const unshare = (lid: string, data: Fields = UNSHARE): Request => updates([lid], data);
const read =
    (lid: string): Request =>
    (db) =>
        db.doc(listDoc(lid)).get();

async function seed(docs: Record<string, Fields>): Promise<void> {
    await env.withSecurityRulesDisabled(async (admin) => {
        for (const [p, data] of Object.entries(docs)) await admin.firestore().doc(p).set(data);
    });
}

beforeAll(async () => {
    env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules: h.RULES } });
    for (const uid of [ALICE, BOB, CAROL, EVE, RITA, DAN, TOM, FRED])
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
        [`households/${String(NUMBERED)}`]: household(BOB, false),
        [member(HOME, BOB)]: membership("owner"),
        [member(String(NUMBERED), BOB)]: membership("owner"),
        [member(HOME, ALICE)]: membership("member"),
        [member(HOME, CAROL)]: membership("member"),
        [member(AWAY, EVE)]: membership("owner"),
        [member(TOMB, DAN)]: membership("member"),
        [marker(HOME, RITA)]: { removedAt: T0 },
        [user(ALICE)]: { householdId: HOME },
        [user(CAROL)]: { householdId: HOME },
        [user(RITA)]: { householdId: HOME },
        [user(DAN)]: { householdId: TOMB },
        [user(TOM)]: { householdId: TOMB },
        ...Object.fromEntries(Object.entries(LISTS).map(([lid, l]) => [listDoc(lid), l])),
        ...Object.fromEntries(ITEMS.map((iid) => [itemDoc("alicePrivate", iid), ITEM])),
    });
});

describe("the owner's unshare in Remove member (O(uid), !existsAfter(members/createdBy))", () => {
    test("verified only: bob unshares a removed member's list shared with his live household", async () => {
        await h.verifiedOnly(c(BOB), unshare("rita1"));
    });

    // L10: 6 lists a batch, each of another former member.
    test("verified only: a page of 6 lists of 6 former members", async () => {
        await h.verifiedOnly(c(BOB), updates(FORMER));
    });

    // The batch order (PLAN 3.1 Remove member): the Remove batch, the unshare pages, the marker
    // delete last. Before the Remove, carol is a member, so her list's unshare is denied.
    // A hand-over empties createdBy (M2-347), so Remove member also runs on a household without it.
    // trace: M2-347
    test.each<[string, string | null]>([
        ["that names its creator", BOB],
        ["whose createdBy a hand-over emptied", null],
    ])(
        "verified only: Remove carol, unshare, delete her marker, on a household %s",
        async (_what, createdBy) => {
            await seed({ [`households/${HOME}`]: { ...household(BOB, false), createdBy } });
            await assertFails(unshare("carolShared")(c(BOB).verified));
            await h.verifiedOnly(c(BOB), (db) => {
                const batch = db.batch();
                batch.delete(db.doc(member(HOME, CAROL)));
                batch.set(db.doc(marker(HOME, CAROL)), { removedAt: NOW });
                return batch.commit();
            });
            await h.verifiedOnly(c(BOB), unshare("carolShared"));
            await h.verifiedOnly(c(BOB), (db) => db.doc(marker(HOME, CAROL)).delete());
            await assertFails(read("carolShared")(c(ALICE).verified));
        },
    );

    // !existsAfter: the unshare may go in the Remove batch itself, where exists() would deny it.
    test("verified only: one batch, carol's member delete, her marker and her list's unshare", async () => {
        await h.verifiedOnly(c(BOB), (db) => {
            const batch = db.batch();
            batch.delete(db.doc(member(HOME, CAROL)));
            batch.set(db.doc(marker(HOME, CAROL)), { removedAt: NOW });
            batch.update(db.doc(listDoc("carolShared")), UNSHARE);
            return batch.commit();
        });
    });

    // Each is denied by its own `is string` guard alone: a number or null still names a path (P4),
    // and no member doc exists under it, so without the guard the unshare passes.
    test.each<[string, string]>([
        ["a sharedWith that is a number, bob's live household", "ritaNumbered"],
        ["a createdBy that is a number", "numberCreator"],
        ["a createdBy that is null", "nullCreator"],
    ])("denied: the owner's unshare of a list with %s", async (_what, lid) => {
        await assertFails(unshare(lid)(c(BOB).verified));
    });

    test.each<[string, string, string]>([
        ["the owner's, of a current member's list", BOB, "carolShared"],
        ["an owner's of another household", EVE, "rita1"],
        ["a plain member's, of another's list", CAROL, "rita1"],
        ["the owner's, of a removed member's private list", BOB, "ritaPrivate"],
    ])("denied: an unshare, %s", async (_what, uid, lid) => {
        await assertFails(unshare(lid)(c(uid).verified));
    });

    test.each<[string, Fields]>([
        ["a share with another household", { sharedWith: AWAY, updatedAt: NOW }],
        ["no updatedAt", { sharedWith: null }],
        // A fixed time, never the request time (the clock can be, to the millisecond), and not T0.
        ["updatedAt not the request time", { sharedWith: null, updatedAt: new Date(1) }],
        ["plus a rename", { ...UNSHARE, name: "Food" }],
        ["plus deleting", { ...UNSHARE, deleting: true }],
        ["plus itemCount", { ...UNSHARE, itemCount: 3 }],
        ["plus countedItem", { ...UNSHARE, countedItem: "i1" }],
        ["plus createdBy to the owner", { ...UNSHARE, createdBy: BOB }],
        ["plus kind", { ...UNSHARE, kind: "COLLECTION" }],
        ["plus an added updatedBy key", { ...UNSHARE, updatedBy: BOB }],
    ])("denied: the owner's write of a removed member's list, %s", async (_what, data) => {
        await assertFails(unshare("rita1", data)(c(BOB).verified));
    });

    // Fred's member doc is gone and tom owns TOMB: under a live TOMB the unshare passes, so only
    // LIVE denies it under the tombstone.
    test("denied: the owner's unshare under a tombstone; allowed once the household is live", async () => {
        await assertFails(unshare("fredShared")(c(TOM).verified));
        await seed({ [`households/${TOMB}`]: household(TOM, false) });
        await h.verifiedOnly(c(TOM), unshare("fredShared"));
    });
});

describe("the creator's unshare, in each batch order (HH-05, HH-06)", () => {
    // PLAN 3.1 Leave: first the unshare pages, then the Leave batch (the member doc, the users-doc
    // clear), so an interrupted Leave leaves private lists; afterwards carol reads neither list.
    test("verified only: Leave, her lists unshared first, then the Leave batch", async () => {
        await h.verifiedOnly(c(ALICE), updates(["alice1", "alice2"]));
        await h.verifiedOnly(c(ALICE), (db) => {
            const batch = db.batch();
            batch.delete(db.doc(member(HOME, ALICE)));
            batch.update(db.doc(user(ALICE)), { householdId: null });
            return batch.commit();
        });
        await assertFails(read("alice1")(c(CAROL).verified));
        await assertFails(read("alice2")(c(CAROL).verified));
    });

    // The removed member's self-heal: the unshare, then the householdId clear (her member doc gone).
    test("verified only: after a removal, her unshare, then her householdId clear", async () => {
        await h.verifiedOnly(c(RITA), updates(["rita1", "rita2"]));
        await assertSucceeds(c(RITA).verified.doc(user(RITA)).update({ householdId: null }));
        await assertFails(read("rita1")(c(BOB).verified));
    });

    // The tombstone self-heal (HH-06): the unshare, then P6 (his member doc) with the clear.
    test("verified only: under a tombstone, his unshare, then P6 and his householdId clear", async () => {
        await h.verifiedOnly(c(DAN), unshare("danShared"));
        await h.verifiedOnly(c(DAN), (db) => {
            const batch = db.batch();
            batch.delete(db.doc(member(TOMB, DAN)));
            batch.update(db.doc(user(DAN)), { householdId: null });
            return batch.commit();
        });
    });

    // The owner's clear after the tombstone cleanup: his own lists unshared first.
    test("verified only: the owner's unshare after the cleanup, then his householdId clear", async () => {
        await h.verifiedOnly(c(TOM), unshare("tomShared"));
        await assertSucceeds(c(TOM).verified.doc(user(TOM)).update({ householdId: null }));
    });
});

// PLAN 3.1 Account deletion (AUTH-04): after the Leave, the app deletes the lists she created, items
// first: the flag, a page of 5 items, the list; then her users doc.
describe("account deletion's own-list deletes (AUTH-04)", () => {
    beforeEach(async () => {
        await env.withSecurityRulesDisabled(async (admin) => {
            await admin.firestore().doc(member(HOME, ALICE)).delete();
        });
        await seed({ [user(ALICE)]: { householdId: null } });
    });

    test("verified only: the flag, a page of 5 items, the list, then the users doc", async () => {
        await h.verifiedOnly(
            c(ALICE),
            updates(["alicePrivate"], { deleting: true, updatedAt: NOW }),
        );
        await h.verifiedOnly(c(ALICE), (db) => {
            const batch = db.batch();
            for (const iid of ITEMS) batch.delete(db.doc(itemDoc("alicePrivate", iid)));
            return batch.commit();
        });
        await h.verifiedOnly(c(ALICE), (db) => db.doc(listDoc("alicePrivate")).delete());
        await assertSucceeds(c(ALICE).verified.doc(user(ALICE)).delete());
    });
});
