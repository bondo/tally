import { initializeTestEnvironment, type RulesTestEnvironment } from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";
import { countedInvite } from "./model";
import { commit as restCommit, token, type Rest, type Write } from "./rest";

// M2-325 (PLAN 3.1 Whole after every update): invitesInWindow, the household's one whole number, stays
// whole in the owner's two updates, the transfer and the soft delete. affectedKeys() takes an int resent
// as a double of the same value for no change, and a count stored as a double denies the app's every
// later +1 (increment) of its window. The JS SDK sends 5.0 as an int, so these writes go over REST, with the token of
// rules-unit-testing's mock users; what the app sends goes through h.verifiedOnly.
// trace: M2-325
let env: RulesTestEnvironment;
let bob: Record<h.Client, h.Db>;
let carol: Record<h.Client, h.Db>;

const [BOB, CAROL] = ["bob", "carol"];
const HOME = "households/household00000000001";
const member = (uid: string): string => `${HOME}/members/${uid}`;
const COUNT = 5;
const int = { invitesInWindow: { integerValue: String(COUNT) } };
const double = { invitesInWindow: { doubleValue: COUNT } };

// The owner's two updates of the household, `more` sent with the household's own fields.
const transfer = (more: Rest): Write[] => [
    { path: HOME, fields: { ownerUid: { stringValue: CAROL }, ...more } },
    { path: member(BOB), fields: { role: { stringValue: "member" } } },
    { path: member(CAROL), fields: { role: { stringValue: "owner" } } },
];
const softDelete = (more: Rest): Write[] => [
    {
        path: HOME,
        fields: {
            ...{ deleted: { booleanValue: true }, name: { stringValue: "" } },
            ...{ createdBy: { nullValue: null }, ...more },
        },
    },
];
const SHAPES: [string, (more: Rest) => Write[]][] = [
    ["transfer", transfer],
    [
        "transfer that empties createdBy",
        (more) => transfer({ createdBy: { nullValue: null }, ...more }),
    ], // trace: M2-346
    ["soft delete", softDelete],
];

const commit = (bearer: string, writes: Write[]): Promise<number> =>
    restCommit(env, bearer, writes);
// The app's +1 of the invite count (Payloads.kt).
const plusOne = (db: h.Db): Promise<void> =>
    db.doc(HOME).update({
        invitesInWindow: firebase.firestore.FieldValue.increment(1),
        countedInvite: countedInvite("the next code"),
    });

beforeAll(async () => {
    env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules: h.RULES } });
    bob = h.connect(env, BOB);
    carol = h.connect(env, CAROL);
}, h.SETUP_TIMEOUT);

afterAll(async () => {
    await env.cleanup();
});

// Bob's household, carol a plain member, its invite window open for an hour with COUNT invites in it.
beforeEach(async () => {
    await env.clearFirestore();
    await env.withSecurityRulesDisabled(async (admin) => {
        const db = admin.firestore();
        const joinedAt = new Date(0);
        await db.doc(HOME).set({
            ...{ name: "Home", createdBy: BOB, createdAt: joinedAt, ownerUid: BOB, deleted: false },
            ...{ inviteWindow: new Date(Date.now() - 3_600_000), invitesInWindow: COUNT },
            countedInvite: countedInvite("the last code"),
        });
        await db.doc(member(BOB)).set({ role: "owner", displayName: "Bob", joinedAt });
        await db.doc(member(CAROL)).set({ role: "member", displayName: "Carol", joinedAt });
    });
});

test("verified only: the app's transfer with a window open, then the new owner's +1", async () => {
    await h.verifiedOnly(bob, (db) => {
        const batch = db.batch();
        batch.update(db.doc(HOME), { ownerUid: CAROL });
        batch.update(db.doc(member(BOB)), { role: "member" });
        batch.update(db.doc(member(CAROL)), { role: "owner" });
        return batch.commit();
    });
    await h.verifiedOnly(carol, plusOne);
});

test("verified only: the app's soft delete with a window open", async () => {
    await h.verifiedOnly(bob, (db) =>
        db.doc(HOME).update({ deleted: true, name: "", createdBy: null }),
    );
});

// The same commit with the count as a whole number is allowed, so only its type denies the double.
describe.each(SHAPES)("The invite count in the owner's %s", (_what, shape) => {
    test("denied: resent as a double of the same value", async () => {
        expect(await commit(token(BOB), shape(double))).toBe(403);
        expect(await commit(token(BOB, false), shape(int))).toBe(403);
        expect(await commit(token(BOB), shape(int))).toBe(200);
    });

    test("denied: the double in a second write of the same commit", async () => {
        const second = (fields: Rest): Write[] => [...shape({}), { path: HOME, fields }];
        expect(await commit(token(BOB), second(double))).toBe(403);
        expect(await commit(token(BOB), second(int))).toBe(200);
    });

    // A double stored before this check denies a +1 until its window ends, but it must not also keep
    // the owner from handing over or deleting the household.
    test("allowed: a count already stored as a double, not sent", async () => {
        expect(await commit("owner", [{ path: HOME, fields: double }])).toBe(200);
        expect(await h.outcome(plusOne(carol.verified))).toBe("denied");
        expect(await commit(token(BOB, false), shape({}))).toBe(403);
        expect(await commit(token(BOB), shape({}))).toBe(200);
    });

    test("allowed: a count already stored as a double, made whole", async () => {
        expect(await commit("owner", [{ path: HOME, fields: double }])).toBe(200);
        expect(await commit(token(BOB), shape(int))).toBe(200);
    });
});

// The +1's own check of the type: 6.0 == 5 + 1, so without it a member could store the count as a double.
// trace: M2-348
test("denied: a member's +1 whose count is a double; allowed as a whole number", async () => {
    const to = (count: Rest[string]): Write[] => {
        const hash = { stringValue: countedInvite("the next code") };
        return [{ path: HOME, fields: { invitesInWindow: count, countedInvite: hash } }];
    };
    expect(await commit(token(CAROL), to({ doubleValue: COUNT + 1 }))).toBe(403);
    expect(await commit(token(CAROL, false), to({ integerValue: String(COUNT + 1) }))).toBe(403);
    expect(await commit(token(CAROL), to({ integerValue: String(COUNT + 1) }))).toBe(200);
});
