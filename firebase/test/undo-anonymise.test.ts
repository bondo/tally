import {
    assertFails,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";

// M2-12 (PLAN 3.1 Items, 3.2 Undo; M2 plan L5, L6; AUTH-04). Undo create: the counted item create
// accepts createdBy = the caller, null, the list's creator or a uid with a member doc in the list's
// sharedWith household, so an Undo never restores a removed member, a stranger or a member of
// another household. Own-uid anonymise: an update that only sets the caller's own createdBy and/or
// updatedBy to null, nothing else and updatedAt unchanged, by anyone who may update the item; never
// while the list is deleting. M2-13 (Q1 A, M2 plan L6): the same update may also null a uid that
// is neither the list's creator nor M(uid) of its sharedWith household (a former member's, any but
// the creator's on a private list), so any member anonymises former members lazily (M2-25). Each
// test seeds its world with rules off; every allow test goes through h.verifiedOnly.
// trace: M2-12 ITEM-03.1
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
// HOME (no member doc), and the list rita created is still shared with it (not yet unshared); dan
// is a tombstone member (his member doc still in TOMB after the soft delete), tom TOMB's owner;
// nobody knows zed.
const [ALICE, BOB, CAROL, EVE] = [h.UID, "bob", "carol", "eve"];
const [RITA, DAN, TOM, ZED] = ["rita", "dan", "tom", "zed"];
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
    ...{ createdAt: T0, updatedAt: T0, itemCount: 1, haveCount: 0 },
});
const SHARED = list(ALICE, HOME);
const LISTS: Record<string, Fields> = {
    alicePrivate: list(ALICE, null),
    aliceShared: SHARED,
    ritaShared: list(RITA, HOME),
    eveShared: list(EVE, AWAY),
    tomShared: list(TOM, TOMB),
};
const listDoc = (lid: string): string => `lists/${lid}`;
const itemDoc = (lid: string, iid = "i1"): string => `lists/${lid}/items/${h.itemId(iid)}`;
// A stored item, added by `createdBy` (alice by default) and last changed by `updatedBy`.
const stored = (
    createdBy: string | null = ALICE,
    updatedBy: string | null = createdBy,
): Fields => ({
    ...{ name: "Milk", have: false, createdBy, createdAt: T0, updatedAt: T0, updatedBy },
});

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
        ...Object.fromEntries(Object.keys(LISTS).map((lid) => [itemDoc(lid), stored()])),
    });
});

// Undo create (L5, PLAN 3.2): the client re-creates a removed item with its original createdBy
// and createdAt, counted like any create (M2-10); updatedBy and updatedAt are the caller and now.
describe("Undo create", () => {
    const undo = (uid: string, lid: string, createdBy: unknown) => async (db: h.Db) => {
        const batch = db.batch();
        const item = { ...stored(), name: "Bread", createdBy, updatedAt: NOW, updatedBy: uid };
        batch.set(db.doc(itemDoc(lid, "i2")), item);
        batch.update(db.doc(listDoc(lid)), {
            ...{ itemCount: firebase.firestore.FieldValue.increment(1) },
            ...{ countedItem: h.itemId("i2"), updatedAt: NOW },
        });
        await batch.commit();
    };

    test.each<[string, string, string, string | null]>([
        ["the caller", CAROL, "aliceShared", CAROL],
        ["null (an adder who is gone)", CAROL, "aliceShared", null],
        ["the list's creator, a member too", CAROL, "aliceShared", ALICE],
        ["another member, the household's owner", CAROL, "aliceShared", BOB],
        ["the list's creator, no member (the list not yet unshared)", CAROL, "ritaShared", RITA],
        ["null, by the creator of a private list", ALICE, "alicePrivate", null],
    ])("verified only: createdBy %s", async (_what, uid, lid, createdBy) => {
        await h.verifiedOnly(c(uid), undo(uid, lid, createdBy));
    });

    test.each<[string, string, string, unknown]>([
        ["a removed member's uid", CAROL, "aliceShared", RITA],
        ["a uid nobody knows", CAROL, "aliceShared", ZED],
        ["a member of another household", CAROL, "aliceShared", EVE],
        ["a member of the creator's household, in a private list", ALICE, "alicePrivate", CAROL],
        ["a number that names a member doc (P4)", CAROL, "aliceShared", 42],
        ["an empty string", CAROL, "aliceShared", ""],
    ])("denied: createdBy %s", async (_what, uid, lid, createdBy) => {
        await seed({ [member(HOME, "42")]: membership("member") });
        await assertFails(undo(uid, lid, createdBy)(c(uid).verified));
    });

    // The caller check alone denies these: a stranger may not name the list's creator or null.
    test.each<[string, string, string, string]>([
        ["a removed member", RITA, "aliceShared", ALICE],
        ["a non-member", EVE, "aliceShared", ALICE],
        ["a tombstone member", DAN, "tomShared", TOM],
    ])("denied: an Undo by %s", async (_what, uid, lid, creator) => {
        await assertFails(undo(uid, lid, creator)(c(uid).verified));
        await assertFails(undo(uid, lid, null)(c(uid).verified));
    });
});

// Own-uid anonymise (L6, AUTH-04, PLAN 3.1 Account deletion): carol's own uids go to null, alone,
// with no list write; pages of 5 items (ADR 0002 (e)).
describe("Own-uid anonymise", () => {
    const LID = "aliceShared";
    const anonymise =
        (data: Fields, lid = LID, iid = "i1") =>
        (db: h.Db) =>
            db.doc(itemDoc(lid, iid)).update(data);
    const BOTH = { createdBy: null, updatedBy: null };

    test.each<[string, Fields, Fields]>([
        ["createdBy", stored(CAROL, BOB), { createdBy: null }],
        ["updatedBy", stored(ALICE, CAROL), { updatedBy: null }],
        ["both", stored(CAROL), BOTH],
        ["createdBy, updatedBy already null", stored(CAROL, null), BOTH],
        ["nothing left to null (a resumed page)", stored(null), BOTH],
    ])("verified only: a member nulls their own %s", async (_what, item, data) => {
        await seed({ [itemDoc(LID)]: item });
        await h.verifiedOnly(c(CAROL), anonymise(data));
    });

    test("verified only: the creator of a private list; the household's owner", async () => {
        await h.verifiedOnly(c(ALICE), anonymise(BOTH, "alicePrivate"));
        await seed({ [itemDoc(LID)]: stored(BOB) });
        await h.verifiedOnly(c(BOB), anonymise(BOTH));
    });

    test("verified only: a page of 5 items in one batch", async () => {
        const ids = ["i1", "i2", "i3", "i4", "i5"];
        await seed(Object.fromEntries(ids.map((iid) => [itemDoc(LID, iid), stored(CAROL)])));
        await h.verifiedOnly(c(CAROL), async (db) => {
            const batch = db.batch();
            for (const iid of ids) batch.update(db.doc(itemDoc(LID, iid)), BOTH);
            await batch.commit();
        });
    });

    test.each<[string, Fields, Fields]>([
        ["another user's createdBy", stored(ALICE, CAROL), BOTH],
        ["another user's updatedBy", stored(CAROL, BOB), BOTH],
        ["another user's createdBy alone", stored(ALICE), { createdBy: null }],
        ["null to the own uid", stored(null), { createdBy: CAROL }],
        ["null to the own uid, updatedBy", stored(null), { updatedBy: CAROL }],
        ["the own uid to another", stored(CAROL), { createdBy: ALICE }],
        ["the own uid to an empty string", stored(CAROL), { createdBy: "" }],
        ["a name changed too", stored(CAROL), { ...BOTH, name: "Oat milk" }],
        ["have changed too", stored(CAROL), { ...BOTH, have: true }],
        ["createdAt changed too", stored(CAROL), { ...BOTH, createdAt: NOW }],
        ["a year set too", stored(CAROL), { ...BOTH, releaseYear: 1999 }],
        ["updatedAt changed", stored(CAROL), { ...BOTH, updatedAt: NOW }],
        ["an unknown key", stored(CAROL), { ...BOTH, color: "red" }],
        ["createdBy removed", stored(CAROL), { createdBy: firebase.firestore.FieldValue.delete() }],
        ["updatedBy removed", stored(CAROL), { updatedBy: firebase.firestore.FieldValue.delete() }],
    ])("denied: %s", async (_what, item, data) => {
        await seed({ [itemDoc(LID)]: item });
        await assertFails(anonymise(data)(c(CAROL).verified));
    });

    // A counted tick with the anonymise: have may not change in it (no counter write).
    test("denied: the anonymise inside a counted tick", async () => {
        await seed({ [itemDoc(LID)]: stored(CAROL) });
        const batch = c(CAROL).verified.batch();
        batch.update(c(CAROL).verified.doc(itemDoc(LID)), { ...BOTH, have: true });
        batch.update(c(CAROL).verified.doc(listDoc(LID)), {
            ...{ haveCount: firebase.firestore.FieldValue.increment(1) },
            ...{ countedItem: h.itemId("i1"), updatedAt: NOW },
        });
        await assertFails(batch.commit());
    });

    // A caller who lost access: removed, a tombstone member, never a member; and a list that is
    // deleting, whose finish step removes the items instead (PLAN 3.1 Account deletion).
    test.each<[string, string, string]>([
        ["a removed member", RITA, "aliceShared"],
        ["a tombstone member", DAN, "tomShared"],
        ["a member of another household", EVE, "aliceShared"],
        ["a member of the creator's household, of a private list", CAROL, "alicePrivate"],
    ])("denied: %s nulls their own uids", async (_what, uid, lid) => {
        await seed({ [itemDoc(lid)]: stored(uid) });
        await assertFails(anonymise(BOTH, lid)(c(uid).verified));
    });

    test("denied: in a list that is deleting; allowed once it is not", async () => {
        await seed({ [itemDoc(LID)]: stored(CAROL) });
        await seed({ [listDoc(LID)]: { ...SHARED, deleting: true } });
        await assertFails(anonymise(BOTH)(c(CAROL).verified));
        await seed({ [listDoc(LID)]: SHARED });
        await h.verifiedOnly(c(CAROL), anonymise(BOTH));
    });
});

// Former-member anonymise (Q1 A, M2 plan L6, PLAN 3.1 Account deletion; M2-13): a uid that is
// neither the list's creator nor has a member doc in its sharedWith household goes to null, alone
// or with the caller's own, by anyone who may update the item; pages of 3 items (ADR 0002 (e)).
// trace: M2-13 HH-05.3
describe("Former-member anonymise", () => {
    const LID = "aliceShared";
    const anonymise =
        (data: Fields, lid = LID, iid = "i1") =>
        (db: h.Db) =>
            db.doc(itemDoc(lid, iid)).update(data);
    const BOTH = { createdBy: null, updatedBy: null };

    test.each<[string, string, string, Fields, Fields]>([
        ["a removed member's createdBy", CAROL, LID, stored(RITA, ALICE), { createdBy: null }],
        [
            "a leaver's updatedBy (no member doc)",
            CAROL,
            LID,
            stored(ALICE, ZED),
            { updatedBy: null },
        ],
        ["another household's member's uid", CAROL, LID, stored(EVE), BOTH],
        ["two former members' uids", CAROL, LID, stored(RITA, ZED), BOTH],
        ["a former member's and the caller's own", CAROL, LID, stored(RITA, CAROL), BOTH],
        [
            "a former member's, a member's updatedBy kept",
            CAROL,
            LID,
            stored(RITA, BOB),
            { createdBy: null },
        ],
        ["a former member's, by the household's owner", BOB, LID, stored(RITA), BOTH],
        ["a former member's, by the list's creator", ALICE, LID, stored(ZED), BOTH],
        [
            "a member of the creator's household, on a private list",
            ALICE,
            "alicePrivate",
            stored(CAROL),
            BOTH,
        ],
        ["any other uid, on a private list", ALICE, "alicePrivate", stored(EVE, ZED), BOTH],
        [
            "a stranger's, on a list whose creator was removed",
            CAROL,
            "ritaShared",
            stored(ZED),
            BOTH,
        ],
        [
            "a stranger's, by the creator of a list shared with a tombstone",
            TOM,
            "tomShared",
            stored(ZED),
            BOTH,
        ],
    ])("verified only: %s", async (_what, uid, lid, item, data) => {
        await seed({ [itemDoc(lid)]: item });
        await h.verifiedOnly(c(uid), anonymise(data, lid));
    });

    // The most calls (ADR 0002 (e)): a member's page of 3, each item with two former members' uids.
    test("verified only: a page of 3 items in one batch, six former members' uids", async () => {
        const ids = ["i1", "i2", "i3"];
        const items = ids.map((iid, i): [string, Fields] => {
            const gone = (k: number): string => `former${String(2 * i + k)}`;
            return [itemDoc(LID, iid), stored(gone(0), gone(1))];
        });
        await seed(Object.fromEntries(items));
        await h.verifiedOnly(c(CAROL), async (db) => {
            const batch = db.batch();
            for (const iid of ids) batch.update(db.doc(itemDoc(LID, iid)), BOTH);
            await batch.commit();
        });
    });

    test.each<[string, string, Fields, Fields]>([
        ["a current member's createdBy", LID, stored(BOB, null), { createdBy: null }],
        ["a current member's updatedBy, with a former's", LID, stored(RITA, BOB), BOTH],
        ["the creator's uid, a member", LID, stored(ALICE, RITA), BOTH],
        ["the creator's uid, no member (not yet unshared)", "ritaShared", stored(RITA, ZED), BOTH],
        ["a former member's uid set to another", LID, stored(RITA), { createdBy: ZED }],
        ["a former member's uid set to the caller's", LID, stored(RITA), { createdBy: CAROL }],
        ["a former member's uid set to an empty string", LID, stored(RITA), { createdBy: "" }],
        ["null to a former member's uid", LID, stored(null), { createdBy: RITA }],
        ["a name changed too", LID, stored(RITA), { ...BOTH, name: "Oat milk" }],
        ["have changed too", LID, stored(RITA), { ...BOTH, have: true }],
        ["createdAt changed too", LID, stored(RITA), { ...BOTH, createdAt: NOW }],
        ["updatedAt changed", LID, stored(RITA), { ...BOTH, updatedAt: NOW }],
        ["an unknown key", LID, stored(RITA), { ...BOTH, color: "red" }],
        [
            "a former member's createdBy removed",
            LID,
            stored(RITA),
            { createdBy: firebase.firestore.FieldValue.delete() },
        ],
    ])("denied: %s", async (_what, lid, item, data) => {
        await seed({ [itemDoc(lid)]: item });
        await assertFails(anonymise(data, lid)(c(CAROL).verified));
    });

    // M(uid) is the member doc: under a tombstone a member's doc stays until the cleanup or their
    // own self-heal deletes it (P6), and only then is the uid a former member's.
    test("denied: a tombstone member's uid while their member doc stays; allowed once it is gone", async () => {
        await seed({ [itemDoc("tomShared")]: stored(DAN) });
        await assertFails(anonymise(BOTH, "tomShared")(c(TOM).verified));
        await env.withSecurityRulesDisabled(async (admin) => {
            await admin.firestore().doc(member(TOMB, DAN)).delete();
        });
        await h.verifiedOnly(c(TOM), anonymise(BOTH, "tomShared"));
    });

    // A uid that is not a string (P4: a number names a document too; no rule stores one) is never a
    // former member's, on a private list or a shared one.
    test.each<[string, string]>([
        ["a private list", ALICE],
        ["a shared list", CAROL],
    ])("denied: a number as createdBy nulled, on %s", async (what, uid) => {
        const lid = what === "a private list" ? "alicePrivate" : LID;
        await seed({ [itemDoc(lid)]: { ...stored(), createdBy: 42 } });
        await assertFails(anonymise({ createdBy: null }, lid)(c(uid).verified));
    });

    // A rejoin between the client's read and its write: the uid is a member's again, so the page is
    // denied as a whole (PLAN 3.2: benign, the app reads again).
    test("denied: a page of 3 in which one uid is a current member's", async () => {
        const ids = ["i1", "i2", "i3"];
        await seed(Object.fromEntries(ids.map((iid) => [itemDoc(LID, iid), stored(RITA)])));
        await seed({ [itemDoc(LID, "i2")]: stored(RITA, BOB) });
        const db = c(CAROL).verified;
        const batch = db.batch();
        for (const iid of ids) batch.update(db.doc(itemDoc(LID, iid)), BOTH);
        await assertFails(batch.commit());
    });

    // A caller who may not update the item: removed, a tombstone member, never a member, a member of
    // the creator's household on a private list; and a list that is deleting.
    test.each<[string, string, string]>([
        ["a removed member", RITA, LID],
        ["a tombstone member", DAN, "tomShared"],
        ["a member of another household", EVE, LID],
        ["a member of the creator's household, of a private list", CAROL, "alicePrivate"],
    ])("denied: %s nulls a former member's uid", async (_what, uid, lid) => {
        await seed({ [itemDoc(lid)]: stored(ZED) });
        await assertFails(anonymise(BOTH, lid)(c(uid).verified));
    });

    test("denied: in a list that is deleting; allowed once it is not", async () => {
        await seed({ [itemDoc(LID)]: stored(RITA) });
        await seed({ [listDoc(LID)]: { ...SHARED, deleting: true } });
        await assertFails(anonymise(BOTH)(c(CAROL).verified));
        await seed({ [listDoc(LID)]: SHARED });
        await h.verifiedOnly(c(CAROL), anonymise(BOTH));
    });
});

// The years in an anonymise (#1602, PLAN 3.1 Whole after every update): affectedKeys() takes an int
// resent as a double of the same value for no change, so the shape checks that a whole year stays
// whole; a double stored would deny every later tick of the item. The JS SDK sends 1990.0 as an int,
// so these writes go over REST, with the token of rules-unit-testing's mock users.
// trace: M2-308
describe("The years in an anonymise", () => {
    const LID = "aliceFilms";
    type Rest = Record<string, { nullValue: null } | { integerValue: string } | Double>;
    type Double = { doubleValue: number };
    const int = (v: number) => ({ integerValue: String(v) });
    const double = (v: number): Double => ({ doubleValue: v });
    const [FIRST, SECOND] = [1990, 2005];
    const YEARS: Fields = { releaseYear: FIRST, reReleaseYear: SECOND };
    const BOTH: Rest = { createdBy: { nullValue: null }, updatedBy: { nullValue: null } };

    // The status of an update of exactly `fields` with this bearer token ("owner": rules off).
    async function patch(bearer: string, fields: Rest): Promise<number> {
        const { host, port } = env.emulators.firestore ?? { host: "", port: 0 };
        const docs = `projects/${h.PROJECT}/databases/(default)/documents`;
        const mask = Object.keys(fields).map((k) => `updateMask.fieldPaths=${k}`);
        const url = `http://${host}:${String(port)}/v1/${docs}/${itemDoc(LID)}?${mask.join("&")}`;
        const headers = {
            ...{ Authorization: `Bearer ${bearer}` },
            ...{ "Content-Type": "application/json" },
        };
        const body = JSON.stringify({ fields });
        return (await fetch(url, { method: "PATCH", headers, body })).status;
    }
    const token = (uid: string, verified = true): string => {
        const part = (v: Fields): string => Buffer.from(JSON.stringify(v)).toString("base64url");
        const claims = {
            ...{ iss: `https://securetoken.google.com/${h.PROJECT}`, aud: h.PROJECT },
            ...{ iat: 0, exp: 3600, auth_time: 0, sub: uid, user_id: uid },
            ...{ email: `${uid}@example.com`, email_verified: verified },
            ...{ firebase: { sign_in_provider: "password", identities: {} } },
        };
        return `${part({ alg: "none", type: "JWT" })}.${part(claims)}.`;
    };

    beforeEach(async () => {
        await seed({ [listDoc(LID)]: { ...SHARED, kind: "COLLECTION" } });
    });

    test("verified only: the app's anonymise of an item with both years", async () => {
        await seed({ [itemDoc(LID)]: { ...stored(CAROL), ...YEARS } });
        await h.verifiedOnly(c(CAROL), (db) =>
            db.doc(itemDoc(LID)).update({ createdBy: null, updatedBy: null }),
        );
    });

    // Each double is denied, and the same write with whole numbers is allowed, so only the type of
    // the year denies it.
    const ITEMS: [string, Fields][] = [
        ["the caller's own uid", stored(CAROL)],
        ["a former member's uid", stored(RITA)],
        ["nothing left to null", stored(null)],
    ];
    const RESENT: [string, Rest, Rest][] = [
        ["releaseYear", { releaseYear: double(FIRST) }, { releaseYear: int(FIRST) }],
        ["reReleaseYear", { reReleaseYear: double(SECOND) }, { reReleaseYear: int(SECOND) }],
        [
            "both years",
            { releaseYear: double(FIRST), reReleaseYear: double(SECOND) },
            { releaseYear: int(FIRST), reReleaseYear: int(SECOND) },
        ],
    ];
    test.each(
        ITEMS.flatMap(([whose, item]) =>
            RESENT.map(([years, doubles, ints]) => ({ years, whose, item, doubles, ints })),
        ),
    )("denied: $years resent as a double, $whose", async ({ item, doubles, ints }) => {
        await seed({ [itemDoc(LID)]: { ...item, ...YEARS } });
        expect(await patch(token(CAROL), { ...BOTH, ...doubles })).toBe(403);
        expect(await patch(token(CAROL, false), { ...BOTH, ...ints })).toBe(403);
        expect(await patch(token(CAROL), { ...BOTH, ...ints })).toBe(200);
    });

    // A double that was stored before the check may stay, or an account deletion (AUTH-04) would be
    // denied by a year someone else spoiled; the item's other year stays whole.
    test.each([
        ["releaseYear", FIRST, "reReleaseYear", SECOND],
        ["reReleaseYear", SECOND, "releaseYear", FIRST],
    ])("a %s of %i stored as a double blocks no anonymise; %s stays whole", async (...row) => {
        const [spoiled, year, other, whole] = row;
        const item = { ...stored(CAROL), ...YEARS };
        const app = (db: h.Db) => db.doc(itemDoc(LID)).update({ createdBy: null, updatedBy: null });
        await seed({ [itemDoc(LID)]: item });
        // The stored year is a double: resent as one it passes, as a whole year's would not.
        expect(await patch(token(CAROL), { [spoiled]: double(year) })).toBe(403);
        expect(await patch("owner", { [spoiled]: double(year) })).toBe(200);
        expect(await patch(token(CAROL), { [spoiled]: double(year) })).toBe(200);
        expect(await patch(token(CAROL), { ...BOTH, [other]: double(whole) })).toBe(403);
        await h.verifiedOnly(c(CAROL), app);
        // Resent as a whole number it is one again, and then stays one.
        expect(await patch(token(CAROL), { [spoiled]: int(year) })).toBe(200);
        expect(await patch(token(CAROL), { [spoiled]: double(year) })).toBe(403);
    });
});
