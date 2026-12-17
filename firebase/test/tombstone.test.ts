import {
    assertFails,
    assertSucceeds,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";

// M1-95, split from M1-11 (PLAN 3.1 Delete household; #199, #205): the owner's soft delete, which
// must clear the name and (M2-16, Q1 A) leave createdBy null; no rule deletes a household doc,
// live or a tombstone; under a tombstone the owner's cleanup (get, list and delete of the members,
// the removed markers and the household's invites, one rule each), a member's delete of their
// own member doc (P6) and a creator's list and delete of their own invites (#281, M1-35.2), and no
// other write.
// Leave and Remove member are M1-11's (leave.test.ts), but for its marker write under a tombstone;
// the transfer, the join, a member's invite create and the own display name under a tombstone are
// denied in their own files. Each test seeds its world with rules off; every allow test goes
// through h.verifiedOnly.
// No test can isolate these: `deleted == true` on the cleanup paths of the invite get and delete
// (a live household's invite is anyone's to get and its owner's to revoke), LIVE on the owner's
// revoke (the cleanup allows the same delete), and since #281 LIVE on the creator's revoke and on
// a member's invite list (the creator's leftover path allows the same under a tombstone). On the
// member reads and the invite list, `deleted == true` of the cleanup is isolated only in a world
// the app never makes (the last describe). Nor on the markers' get,
// list and delete: the owner of a live household gets, lists and deletes them too (M1-11).
// trace: M1-95 HH-06.5
type Fields = Record<string, unknown>;
type Clients = Record<h.Client, h.Db>;
type Request = (db: h.Db) => Promise<unknown>;
let env: RulesTestEnvironment;
let alice: Clients;
let bob: Clients;
let dan: Clients;
let erin: Clients;
let frank: Clients;

const ALICE = h.UID;
const BOB = "bob";
const DAN = "dan";
const ERIN = "erin";
const FRANK = "frank";
const GUS = "gus";
const HOME = "household00000000001";
const TOMB = "household00000000003";
const T0 = new Date(0);
const DAY = 86_400_000;
const NOW = firebase.firestore.FieldValue.serverTimestamp();
const code = (hid: string, c: string): string => `${hid}_${c.repeat(22)}`;
const household = (hid: string): string => `households/${hid}`;
const member = (hid: string, uid: string): string => `households/${hid}/members/${uid}`;
const marker = (hid: string, uid: string): string => `households/${hid}/removed/${uid}`;
const invite = (c: string): string => `invites/${c}`;
const user = (uid: string): string => `users/${uid}`;
const membership = (role: string): Fields => ({ role, displayName: "Name", joinedAt: T0 });
const LIVE: Fields = { name: "Home", createdBy: BOB, createdAt: T0, ownerUid: BOB, deleted: false };
// The soft delete as the app sends it (#205: the name cleared; Q1 A, M2-16: createdBy nulled).
const SOFT: Fields = { deleted: true, name: "", createdBy: null };
// A stored invite of the tombstone (or `householdId`), open for a day or (expiresIn < 0) expired.
const stored = (createdBy: string, expiresIn = DAY, householdId = TOMB): Fields => ({
    householdId,
    householdName: "Old home", // the name outlives the household until the cleanup (#281)
    createdBy,
    createdAt: T0,
    expiresAt: new Date(Date.now() + expiresIn),
});
const get = (p: string) => (db: h.Db) => db.doc(p).get();
const set = (p: string, data: Fields) => (db: h.Db) => db.doc(p).set(data);
const remove = (p: string) => (db: h.Db) => db.doc(p).delete();
const membersOf = (hid: string) => (db: h.Db) => db.collection(`${household(hid)}/members`).get();
const markersOf = (hid: string) => (db: h.Db) => db.collection(`${household(hid)}/removed`).get();
const invitesOf = (hid: string) => (db: h.Db) =>
    db.collection("invites").where("householdId", "==", hid).get();

// One batch deleting each path.
function deleteAll(db: h.Db, paths: string[]): Promise<void> {
    const batch = db.batch();
    for (const p of paths) batch.delete(db.doc(p));
    return batch.commit();
}

// Documents set, or deleted where null, with rules off.
async function seed(docs: Record<string, Fields | null>): Promise<void> {
    await env.withSecurityRulesDisabled(async (admin) => {
        for (const [p, data] of Object.entries(docs)) {
            const ref = admin.firestore().doc(p);
            await (data === null ? ref.delete() : ref.set(data));
        }
    });
}

beforeAll(async () => {
    env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules: h.RULES } });
    alice = h.connect(env);
    bob = h.connect(env, BOB);
    dan = h.connect(env, DAN);
    erin = h.connect(env, ERIN);
    frank = h.connect(env, FRANK);
}, h.SETUP_TIMEOUT);

afterAll(async () => {
    await env.cleanup();
});

// HOME: bob's, alice a plain member. TOMB: dan soft-deleted it (createdBy seeded null, PLAN 3.1
// field validation); neither his cleanup nor erin's self-heal has run, so both member docs, gus's
// leftover marker, erin's open invite and dan's expired one are still there, and both users docs
// point at it. Frank is in no household.
beforeEach(async () => {
    await env.clearFirestore();
    await seed({
        [household(HOME)]: LIVE,
        [household(TOMB)]: { ...LIVE, name: "", createdBy: null, ownerUid: DAN, deleted: true },
        [member(HOME, BOB)]: membership("owner"),
        [member(HOME, ALICE)]: membership("member"),
        [member(TOMB, DAN)]: membership("owner"),
        [member(TOMB, ERIN)]: membership("member"),
        [marker(TOMB, GUS)]: { removedAt: T0 },
        [invite(code(TOMB, "e"))]: stored(ERIN),
        [invite(code(TOMB, "d"))]: stored(DAN, -DAY),
        [user(DAN)]: { householdId: TOMB },
        [user(ERIN)]: { householdId: TOMB },
        [user(FRANK)]: { householdId: null },
    });
});

describe("Delete household: the soft delete", () => {
    // #205: deleted false -> true and the name cleared; Q1 A (M2-16): createdBy null after it;
    // nothing else. On a household whose createdBy is already null it need not be written.
    test.each<[string, Fields, Fields]>([
        ["created by its owner", {}, SOFT],
        ["created by null", { createdBy: null }, SOFT],
        [
            "created by null, createdBy not written",
            { createdBy: null },
            { deleted: true, name: "" },
        ],
    ])("verified only: the owner's, on a household %s", async (_what, fields, data) => {
        await seed({ [household(HOME)]: { ...LIVE, ...fields } });
        await h.verifiedOnly(bob, (db) => db.doc(household(HOME)).update(data));
    });

    // O(uid): the name is cleared, so only the caller check can deny.
    test.each<[string, () => h.Db]>([
        ["a plain member", () => alice.verified],
        ["a signed-in non-member", () => frank.verified],
    ])("denied: a soft delete by %s", async (_who, db) => {
        await assertFails(db().doc(household(HOME)).update(SOFT));
    });

    test.each<[string, Fields]>([
        ["the name kept", { deleted: true, createdBy: null }],
        ["another name, not cleared", { ...SOFT, name: "Gone" }],
        ["the name cleared, deleted still false", { name: "", createdBy: null }],
        ["createdBy kept (Q1 A)", { deleted: true, name: "" }],
        ["createdBy another uid", { ...SOFT, createdBy: ALICE }],
        ["createdBy its stored uid, written", { ...SOFT, createdBy: BOB }],
        ["createdBy removed", { ...SOFT, createdBy: firebase.firestore.FieldValue.delete() }],
        ["ownerUid changed too", { ...SOFT, ownerUid: ALICE }],
        ["ownerUid nulled too", { ...SOFT, ownerUid: null }],
        ["createdAt changed too", { ...SOFT, createdAt: NOW }],
        ["an unknown field", { ...SOFT, color: "red" }],
    ])("denied: the owner's soft delete with %s", async (_what, data) => {
        await assertFails(bob.verified.doc(household(HOME)).update(data));
    });

    // A tombstone stays one: even the same soft delete again is a write under it.
    test.each<[string, Fields]>([
        ["deleted true -> false", { deleted: false }],
        ["deleted true -> false and a name", { deleted: false, name: "Back" }],
        ["a name", { name: "Back" }],
        ["the soft delete again", SOFT],
    ])("denied: the owner's update of his tombstone, %s", async (_what, data) => {
        await assertFails(dan.verified.doc(household(TOMB)).update(data));
    });
});

// #199: no rule deletes a household doc, so an id that has existed is never free again.
test.each<[string, () => h.Db, string]>([
    ["the owner, his tombstone", () => dan.verified, TOMB],
    ["the owner, his live household", () => bob.verified, HOME],
    ["a plain member, the live household", () => alice.verified, HOME],
    ["a plain member, the tombstone", () => erin.verified, TOMB],
    ["a signed-in non-member", () => frank.verified, HOME],
])("denied: a delete of the household doc by %s", async (_who, db, hid) => {
    await assertFails(remove(household(hid))(db()));
});

describe("Delete household: the owner's cleanup under the tombstone", () => {
    // O(uid) while deleted == true, on the tombstone seeded with createdBy null; with the tombstone
    // read (M1-08), the owner's start resumes the cleanup from these.
    test.each<[string, Request]>([
        ["the tombstone", get(household(TOMB))],
        ["a member doc", get(member(TOMB, ERIN))],
        ["the members", membersOf(TOMB)],
        ["a removed marker", get(marker(TOMB, GUS))],
        ["the removed markers", markersOf(TOMB)],
        ["an invite", get(invite(code(TOMB, "e")))],
        ["the invites, by householdId", invitesOf(TOMB)],
    ])("verified only: the owner reads %s", async (_what, read) => {
        await h.verifiedOnly(dan, read);
    });

    // PLAN 3.1: invites, then removed markers, then members, a page each; then the owner's clear
    // of his householdId (M1-08's rule; the own users doc needs no verified email). The tombstone
    // stays.
    test("verified only: the cleanup pages; then the owner's clear; no tombstone delete", async () => {
        const pages = [
            [invite(code(TOMB, "e")), invite(code(TOMB, "d"))],
            [marker(TOMB, GUS)],
            [member(TOMB, ERIN), member(TOMB, DAN)],
        ];
        for (const paths of pages) await h.verifiedOnly(dan, (db) => deleteAll(db, paths));
        await assertSucceeds(dan.verified.doc(user(DAN)).update({ householdId: null }));
        await assertFails(remove(household(TOMB))(dan.verified));
    });

    // Nobody but the owner: a plain member of the tombstone (their own member doc is P6's) and a
    // signed-in non-member.
    const plain = (): h.Db => erin.verified;
    const outsider = (): h.Db => frank.verified;
    test.each<[string, () => h.Db, Request]>([
        ["a plain member deletes the owner's member doc", plain, remove(member(TOMB, DAN))],
        ["a plain member deletes the removed marker", plain, remove(marker(TOMB, GUS))],
        ["a plain member gets the removed marker", plain, get(marker(TOMB, GUS))],
        ["a plain member lists the removed markers", plain, markersOf(TOMB)],
        ["a plain member lists the invites by householdId", plain, invitesOf(TOMB)],
        ["a non-member deletes a member doc", outsider, remove(member(TOMB, ERIN))],
        ["a non-member deletes an invite", outsider, remove(invite(code(TOMB, "e")))],
        ["a non-member lists the members", outsider, membersOf(TOMB)],
    ])("denied: %s", async (_what, db, request) => {
        await assertFails(request(db()));
    });

    // The cleanup needs deleted == true: in a live household the owner deletes a member doc only
    // through Remove member (M1-11), never his own.
    test.each<[string, string]>([
        ["a plain member's, without the removed marker", ALICE],
        ["his own", BOB],
    ])("denied: the owner of a live household deletes %s member doc", async (_what, uid) => {
        await assertFails(remove(member(HOME, uid))(bob.verified));
    });
});

// A delete of no doc is allowed too: after the owner's cleanup, or in a resumed self-heal, the
// member's app sends the same batch (S1-01).
describe("P6: a member deletes their own member doc under the tombstone", () => {
    test.each<[string, boolean, boolean]>([
        ["alone", false, false],
        ["in one batch with the users-doc clear", true, false],
        ["alone, the doc already gone", false, true],
        ["in one batch with the users-doc clear, the doc already gone", true, true],
    ])("verified only: %s", async (_what, clear, gone) => {
        if (gone) await seed({ [member(TOMB, ERIN)]: null });
        await h.verifiedOnly(erin, (db) => {
            const batch = db.batch();
            batch.delete(db.doc(member(TOMB, ERIN)));
            if (clear) batch.update(db.doc(user(ERIN)), { householdId: null });
            return batch.commit();
        });
    });
});

// #281: the invites a member created keep their uid and the household's name (P2) after the soft
// delete clears the household's own. Under the tombstone their creator lists (householdId and
// createdBy == uid) and deletes them, as P6 deletes their member doc; the self-heal does both before
// it clears householdId. Neither needs the member doc, so a start after a crash between the two, or
// after the owner's cleanup deleted it, finishes. The get stays the owner's (invites.test.ts).
describe("#281: a member lists and deletes the invites they created under the tombstone", () => {
    const invitesBy = (hid: string, uid: string) => (db: h.Db) =>
        db
            .collection("invites")
            .where("householdId", "==", hid)
            .where("createdBy", "==", uid)
            .get();

    test.each<[string, boolean]>([
        ["", false],
        [", her member doc already gone", true],
    ])("verified only: erin lists hers%s", async (_what, gone) => {
        if (gone) await seed({ [member(TOMB, ERIN)]: null });
        await h.verifiedOnly(erin, invitesBy(TOMB, ERIN));
        const got = await invitesBy(TOMB, ERIN)(erin.verified);
        expect(got.docs.map((d) => d.id)).toEqual([code(TOMB, "e")]);
    });

    test.each<[string, boolean, string[]]>([
        ["her open invite, alone", false, [invite(code(TOMB, "e"))]],
        ["her open invite, her member doc already gone", true, [invite(code(TOMB, "e"))]],
        [
            "the self-heal's batch: her invite, then her member doc (P6)",
            false,
            [invite(code(TOMB, "e")), member(TOMB, ERIN)],
        ],
    ])("verified only: erin deletes %s", async (_what, gone, paths) => {
        if (gone) await seed({ [member(TOMB, ERIN)]: null });
        await h.verifiedOnly(erin, (db) => deleteAll(db, paths));
    });

    // Only her own: not another member's (dan's expired one; the owner's cleanup deletes it), and
    // nobody else hers; the list path needs deleted == true (a removed member's own invites of a
    // live household: invites.test.ts).
    test.each<[string, () => h.Db, Request]>([
        ["a plain member lists another member's", () => erin.verified, invitesBy(TOMB, DAN)],
        [
            "a plain member deletes another member's",
            () => erin.verified,
            remove(invite(code(TOMB, "d"))),
        ],
        ["a non-member lists a member's", () => frank.verified, invitesBy(TOMB, ERIN)],
        ["a plain member, signed out, lists hers", () => erin.anonymous, invitesBy(TOMB, ERIN)],
    ])("denied: %s", async (_what, db, request) => {
        await assertFails(request(db()));
    });

    // The accepted residual (PLAN 3.1 Query invites, as P6's delete of no doc): the list needs no
    // M(uid), so a non-member's query of his own invites of the tombstone gets none, where one of a
    // live household is denied (invites.test.ts), which tells him the household was deleted.
    test("verified only: a non-member lists his own of the tombstone and gets none", async () => {
        await h.verifiedOnly(frank, invitesBy(TOMB, FRANK));
        expect((await invitesBy(TOMB, FRANK)(frank.verified)).empty).toBe(true);
    });
});

// PLAN 3.1: under a tombstone nothing is written but the cleanup deletes, P6 and #281; the cleanup only
// reads, lists and deletes. LIVE and the missing count (M2-15.1) deny the invite, which names the
// tombstone's name, and LIVE alone denies Remove member's marker of erin, whose member doc the
// cleanup deletes in the same batch (M1-11).
const ASKED: Fields = { ...stored(DAN), householdName: "", createdAt: NOW };
const removes = (uid: string) => (db: h.Db) =>
    db
        .batch()
        .delete(db.doc(member(TOMB, uid)))
        .set(db.doc(marker(TOMB, uid)), { removedAt: NOW })
        .commit();
test.each<[string, Request]>([
    ["creates a member doc", set(member(TOMB, FRANK), { ...membership("member"), joinedAt: NOW })],
    ["updates a member doc", (db) => db.doc(member(TOMB, ERIN)).update({ displayName: "Erin" })],
    ["creates an invite", set(invite(code(TOMB, "n")), ASKED)],
    ["overwrites a removed marker", set(marker(TOMB, GUS), { removedAt: NOW })],
    ["creates a removed marker", set(marker(TOMB, FRANK), { removedAt: NOW })],
    ["removes erin: her member doc and her marker", removes(ERIN)],
])("denied under the tombstone: the owner %s", async (_what, request) => {
    await assertFails(request(dan.verified));
});

// Erin's leftover marker (removed and rejoined before the soft delete): only the overwrite's LIVE
// denies it in the batch whose cleanup deletes her member doc.
test("denied under the tombstone: the owner removes erin, overwriting her leftover marker", async () => {
    await seed({ [marker(TOMB, ERIN)]: { removedAt: T0 } });
    await assertFails(removes(ERIN)(dan.verified));
});

// The cleanup reads on their own, in a world the app never makes: frank owns NEST, which is live,
// with no member doc there, so only the cleanup's `deleted == true` can deny his reads; a rule that
// let the owner read without it would let him in.
describe("The cleanup reads need deleted == true", () => {
    const NEST = "household00000000004";

    beforeEach(async () => {
        await seed({
            [household(NEST)]: { ...LIVE, createdBy: FRANK, ownerUid: FRANK },
            [member(NEST, ALICE)]: membership("member"),
            [invite(code(NEST, "a"))]: stored(ALICE, DAY, NEST),
        });
    });

    test.each<[string, Request]>([
        ["a member doc", get(member(NEST, ALICE))],
        ["the members", membersOf(NEST)],
        ["the invites, by householdId", invitesOf(NEST)],
    ])("denied: the owner of a live household, no member there, reads %s", async (_what, read) => {
        await assertFails(read(frank.verified));
    });
});
