import {
    assertFails,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";
import { countedInvite } from "./model";

// M2-15 (PLAN 3.1 Create invite, the invite cap; M2 plan L8, #204): a member's household update that
// counts an invite, one of two shapes. +1: inviteWindow kept, inside the live window, invitesInWindow
// up by exactly 1 to at most 20. New window: only without the keys or once the window has ended,
// inviteWindow the request time and invitesInWindow 1. Both set countedInvite, a hash (64 upper-case
// hex characters), and change nothing else. The invite create's own check of the update (getAfter
// and the hash of its code) is M2-15.1's, so these tests send the update alone, and one in the
// app's batch with its invite. Each test seeds its world with rules off; every allow test goes
// through h.verifiedOnly.
type Fields = Record<string, unknown>;
type Clients = Record<h.Client, h.Db>;
let env: RulesTestEnvironment;
let alice: Clients;
let bob: Clients;
let dan: Clients;
let erin: Clients;
let eve: Clients;
let frank: Clients;

const ALICE = h.UID;
const BOB = "bob";
const DAN = "dan";
const ERIN = "erin";
const EVE = "eve";
const FRANK = "frank";
const HOME = "household00000000001";
const AWAY = "household00000000002";
const TOMB = "household00000000003";
const T0 = new Date(0);
const HOUR = 3_600_000;
const DAY = 24 * HOUR;
const NOW = firebase.firestore.FieldValue.serverTimestamp();
const PLUS_ONE = firebase.firestore.FieldValue.increment(1);
const CODE = `${HOME}_${"n".repeat(22)}`;
const HASH = countedInvite(CODE);
const member = (hid: string, uid: string): string => `households/${hid}/members/${uid}`;
const membership = (role: string): Fields => ({ role, displayName: "Name", joinedAt: T0 });
const household = (ownerUid: string, deleted = false): Fields => ({
    name: deleted ? "" : "Home",
    createdBy: ownerUid,
    createdAt: T0,
    ownerUid,
    deleted,
});
// A window that opened `ago` ms before the test, with `count` invites in it.
const windowOf = (ago: number, count: number): Fields => ({
    inviteWindow: new Date(Date.now() - ago),
    invitesInWindow: count,
    countedInvite: countedInvite(`${HOME}_${"o".repeat(22)}`),
});
const LIVE = windowOf(HOUR, 1); // opened an hour ago, one invite counted
const ENDED = windowOf(DAY + HOUR, 20); // opened 25 hours ago, full
// The app's two shapes (PLAN 3.1): +1 with increment(1), a new window with serverTimestamp().
const plusOne = (fields: Fields = {}): Fields => ({
    invitesInWindow: PLUS_ONE,
    countedInvite: HASH,
    ...fields,
});
const newWindow = (fields: Fields = {}): Fields => ({
    inviteWindow: NOW,
    invitesInWindow: 1,
    countedInvite: HASH,
    ...fields,
});
const update = (db: h.Db, data: Fields, hid = HOME): Promise<void> =>
    db.doc(`households/${hid}`).update(data);

// Documents set with rules off.
async function seed(docs: Record<string, Fields>): Promise<void> {
    await env.withSecurityRulesDisabled(async (admin) => {
        for (const [p, data] of Object.entries(docs)) await admin.firestore().doc(p).set(data);
    });
}
// HOME with the window keys of `window`, or without them ({}).
const homeWith = (window: Fields): Promise<void> =>
    seed({ [`households/${HOME}`]: { ...household(BOB), ...window } });

beforeAll(async () => {
    env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules: h.RULES } });
    alice = h.connect(env);
    bob = h.connect(env, BOB);
    dan = h.connect(env, DAN);
    erin = h.connect(env, ERIN);
    eve = h.connect(env, EVE);
    frank = h.connect(env, FRANK);
});

afterAll(async () => {
    await env.cleanup();
});

// HOME: bob's, alice a plain member, no window yet. AWAY: eve's. TOMB: dan's tombstone, erin's
// member doc still there, with a live window. Frank is in no household.
beforeEach(async () => {
    await env.clearFirestore();
    await seed({
        [`households/${HOME}`]: household(BOB),
        [`households/${AWAY}`]: household(EVE),
        [`households/${TOMB}`]: { ...household(DAN, true), ...LIVE },
        [member(HOME, BOB)]: membership("owner"),
        [member(HOME, ALICE)]: membership("member"),
        [member(AWAY, EVE)]: membership("owner"),
        [member(TOMB, DAN)]: membership("owner"),
        [member(TOMB, ERIN)]: membership("member"),
    });
});

describe("The invite cap: a member's household update", () => {
    test.each<[string, () => Clients, Fields, Fields]>([
        ["a new window on a household without the keys", () => alice, {}, newWindow()],
        ["the owner's new window", () => bob, {}, newWindow()],
        ["the second invite, +1", () => alice, LIVE, plusOne()],
        ["the 20th, +1 from 19", () => alice, windowOf(HOUR, 19), plusOne()],
        [
            "the 20th as an absolute count",
            () => alice,
            windowOf(HOUR, 19),
            plusOne({ invitesInWindow: 20 }),
        ],
        ["+1 a minute before the window ends", () => alice, windowOf(DAY - 60_000, 5), plusOne()],
        [
            "a new window a day and a minute after the last",
            () => alice,
            windowOf(DAY + 60_000, 20),
            newWindow(),
        ],
        ["a new window after a full one ended", () => alice, ENDED, newWindow()],
    ])("verified only: %s", async (_what, caller, window, data) => {
        await homeWith(window);
        await h.verifiedOnly(caller(), (db) => update(db, data));
    });

    // The app's batch (PLAN 3.1): the invite and the household update together.
    test("verified only: the invite create and the update in one batch", async () => {
        await h.verifiedOnly(alice, (db) => {
            const invite = {
                householdId: HOME,
                householdName: "Home",
                createdBy: ALICE,
                createdAt: NOW,
                expiresAt: new Date(Date.now() + 6 * DAY),
            };
            return db
                .batch()
                .set(db.doc(`invites/${CODE}`), invite)
                .update(db.doc(`households/${HOME}`), newWindow())
                .commit();
        });
    });

    test.each<[string, Fields, Fields]>([
        ["the 21st, +1 from 20", windowOf(HOUR, 20), plusOne()],
        ["+2", LIVE, plusOne({ invitesInWindow: 3 })],
        ["a decrease", windowOf(HOUR, 5), plusOne({ invitesInWindow: 4 })],
        ["a count kept (countedInvite alone)", LIVE, { countedInvite: HASH }],
        ["+1 once the window has ended", windowOf(DAY + 60_000, 5), plusOne()],
        ["+1 without the keys", {}, plusOne()],
        ["+1 moving the window forward", LIVE, plusOne({ inviteWindow: NOW })],
        ["+1 moving the window back", LIVE, plusOne({ inviteWindow: T0 })],
        ["an early reset: a new window inside the live one", windowOf(HOUR, 20), newWindow()],
        ["an early reset a minute before the window ends", windowOf(DAY - 60_000, 20), newWindow()],
        ["a new window with a count of 0", {}, newWindow({ invitesInWindow: 0 })],
        ["a new window with a count of 2", {}, newWindow({ invitesInWindow: 2 })],
        ["a new window with a count that is a string", {}, newWindow({ invitesInWindow: "1" })],
        [
            "a new window at a stored time",
            {},
            newWindow({ inviteWindow: new Date(Date.now() - HOUR) }),
        ],
        ["a new window without countedInvite", {}, { inviteWindow: NOW, invitesInWindow: 1 }],
        ["a new window without its count", {}, { inviteWindow: NOW, countedInvite: HASH }],
        ["+1 without countedInvite", LIVE, { invitesInWindow: PLUS_ONE }],
        ["countedInvite in lower case", LIVE, plusOne({ countedInvite: HASH.toLowerCase() })],
        ["countedInvite of 63 characters", LIVE, plusOne({ countedInvite: HASH.slice(1) })],
        ["countedInvite of 65 characters", LIVE, plusOne({ countedInvite: `${HASH}A` })],
        ["countedInvite with a G", LIVE, plusOne({ countedInvite: `G${HASH.slice(1)}` })],
        ["countedInvite that is a number", LIVE, plusOne({ countedInvite: 42 })],
        ["+1 and another key", LIVE, plusOne({ name: "Other" })],
        ["a new window and another key", {}, newWindow({ color: "red" })],
        ["+1 with the soft delete", LIVE, plusOne({ deleted: true, name: "" })],
    ])("denied: %s", async (_what, window, data) => {
        await homeWith(window);
        await assertFails(update(alice.verified, data));
    });

    // M(uid) and LIVE: erin's member doc is still under the tombstone, whose window is live.
    test.each<[string, () => h.Db, string, Fields]>([
        ["a user in no household", () => frank.verified, HOME, newWindow()],
        ["a member of another household", () => eve.verified, HOME, newWindow()],
        ["a member, under a tombstone", () => erin.verified, TOMB, plusOne()],
        ["the owner, under a tombstone", () => dan.verified, TOMB, plusOne()],
        ["a member, signed out", () => alice.anonymous, HOME, newWindow()],
    ])("denied: an update by %s", async (_what, db, hid, data) => {
        await assertFails(update(db(), data, hid));
    });
});
