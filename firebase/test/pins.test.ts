import {
    assertFails,
    assertSucceeds,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";

// trace: M2-197 LIST-05.3 LIST-05.7
// M2-197, my pinned lists (PLAN 3.1, M2.md N1 to N3): `pinned` in the caller's own users doc, optional,
// a list of at most 500 auto-ids. The app sends one id by arrayUnion or arrayRemove; the rules see the
// whole list after it. The own users doc needs no verified email, so no test here is verifiedOnly.
let env: RulesTestEnvironment;
let dbs: Record<h.Client, h.Db>;

const BOB = "bob";
const HOME = "household00000000001";
const AWAY = "household00000000002";
const NEW = "household00000000003";
const CODE = `${HOME}_${"s".repeat(22)}`;
const T0 = new Date(0);
const { FieldValue, Blob, GeoPoint } = firebase.firestore;
const user = (uid = h.UID): string => `users/${uid}`;
const member = (hid: string, uid = h.UID): string => `households/${hid}/members/${uid}`;
const add = (...ids: unknown[]): object => ({ pinned: FieldValue.arrayUnion(...ids) });
const remove = (...ids: unknown[]): object => ({ pinned: FieldValue.arrayRemove(...ids) });
// The n-th of many different auto-ids, and the first `n` of them.
const id = (n: number): string => `List${String(n).padStart(16, "0")}`;
const ids = (n: number): string[] => Array.from({ length: n }, (_v, i) => id(i));
const [A, B, C] = [id(1000), id(1001), id(1002)];

async function seed(docs: Record<string, object>): Promise<void> {
    await env.withSecurityRulesDisabled(async (admin) => {
        for (const [p, data] of Object.entries(docs)) await admin.firestore().doc(p).set(data);
    });
}

async function stored(path = user()): Promise<unknown> {
    let data: unknown;
    await env.withSecurityRulesDisabled(async (admin) => {
        data = (await admin.firestore().doc(path).get()).data();
    });
    return data;
}

beforeAll(async () => {
    env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules: h.RULES } });
    dbs = h.connect(env);
}, h.SETUP_TIMEOUT);

afterAll(async () => {
    await env.cleanup();
});

// Bob's live households HOME and AWAY; alice is a plain member of HOME, with bob's invite open.
beforeEach(async () => {
    await env.clearFirestore();
    const home = { name: "Home", createdBy: BOB, createdAt: T0, ownerUid: BOB, deleted: false };
    await seed({
        [`households/${HOME}`]: home,
        [`households/${AWAY}`]: home,
        [member(HOME, BOB)]: { role: "owner", displayName: "Bob", joinedAt: T0 },
        [member(HOME)]: { role: "member", displayName: "Alice", joinedAt: T0 },
        [`invites/${CODE}`]: {
            ...{ householdId: HOME, householdName: "Home", createdBy: BOB, createdAt: T0 },
            expiresAt: new Date(Date.now() + 86_400_000),
        },
    });
});

describe("a pin and an unpin of my own", () => {
    describe.each<[string, string | null]>([
        ["in a household", HOME],
        ["in no household", null],
    ])("%s", (_where, householdId) => {
        test.each<[string, string[] | undefined, object, string[]]>([
            ["the first pin", undefined, add(A), [A]],
            ["one more", [A], add(B), [A, B]],
            ["the same again", [A, B], add(A), [A, B]],
            ["one removed", [A, B], remove(A), [B]],
            ["the last one removed", [A], remove(A), []],
            ["one removed that is not there", [A], remove(B), [A]],
            ["the 500th", ids(499), add(A), [...ids(499), A]],
            ["the 500 there again", ids(500), add(id(0)), ids(500)],
        ])("allowed: %s", async (_what, before, data, after) => {
            const rest = { householdId, name: "Alice" };
            await seed({ [user()]: { ...rest, ...(before && { pinned: before }) } });
            await assertSucceeds(dbs.verified.doc(user()).update(data));
            expect(await stored()).toEqual({ ...rest, pinned: after });
        });
    });

    test("allowed: a pin before the email is verified, as with the name", async () => {
        await seed({ [user()]: { householdId: null } });
        await assertSucceeds(dbs.unverified.doc(user()).update(add(A)));
    });

    test("allowed: exactly 500 at once, in an update and in a create", async () => {
        await assertSucceeds(dbs.verified.doc(user()).set({ householdId: null, pinned: ids(500) }));
        await assertSucceeds(dbs.verified.doc(user()).update({ pinned: ids(500).reverse() }));
    });

    test("allowed: my own read of them", async () => {
        await seed({ [user()]: { householdId: HOME, pinned: [A] } });
        expect((await dbs.verified.doc(user()).get()).data()).toEqual({
            householdId: HOME,
            pinned: [A],
        });
    });
});

// LIST-05.7: the server's half of the limit; the app refuses the 501st before it sends it (N9).
test("denied: the 501st, by arrayUnion, and the pins stay as they were", async () => {
    await seed({ [user()]: { householdId: null, pinned: ids(500) } });
    await assertFails(dbs.verified.doc(user()).update(add(A)));
    expect(await stored()).toEqual({ householdId: null, pinned: ids(500) });
});

// Each value in an update of a users doc and in a create of one. The text of 20 characters and the
// empty map have the size of a valid list; two ids in one entry have the characters of one.
describe.each(["update", "create"])("denied, in an %s:", (op) => {
    test.each<[string, unknown]>([
        ["501 ids", ids(501)],
        ["a text", A],
        ["an empty text", ""],
        ["a number", 20],
        ["true", true],
        ["an empty map", {}],
        ["a map of an id", { [A]: A }],
        ["null", null],
        ["an entry that is a number", [A, 42]],
        ["an entry that is a boolean", [A, true]],
        ["an entry that is a map", [A, { id: B }]],
        ["an entry that is null", [A, null]],
        ["an entry that is a time", [A, T0]],
        ["an entry that is a place", [A, new GeoPoint(1, 2)]],
        // 15 bytes are 20 characters in base64, and 20 bytes can be the characters of an id.
        ["an entry of 15 bytes", [A, Blob.fromUint8Array(new Uint8Array(15).fill(65))]],
        ["an entry of the bytes of an id", [A, Blob.fromUint8Array(Buffer.from(B))]],
        ["an id of 19 characters", [A.slice(1)]],
        ["an id of 21 characters", [`${A}x`]],
        ["ids of 19 and 21 characters", [A.slice(1), `${B}x`]],
        ["an id with a _", [`${A.slice(1)}_`]],
        ["an id with a line break after it", [`${A.slice(1)}\n`]],
        ["an empty text as an entry", [""]],
        ["an empty text beside an id", [A, ""]],
        ["one entry of two ids and a comma", [`${A},${B}`]],
        ["500 entries of two ids each", ids(500).map((i) => `${i},${A}`)],
        ["one entry of 500 ids", [ids(500).join(",")]],
        ["a moved comma", [`${A},`, B.slice(1)]],
        ["an entry of two ids, and an empty one", [`${A},${B}`, ""]],
        ["a comma of its own", [A, ",", B]],
    ])("%s", async (_what, pinned) => {
        const doc = dbs.verified.doc(user());
        if (op === "update") await seed({ [user()]: { householdId: null, pinned: [C] } });
        await assertFails(
            op === "update" ? doc.update({ pinned }) : doc.set({ householdId: null, pinned }),
        );
    });
});

// LIST-05.3: nobody but me sees or changes my pins, not even the owner of my household.
test("denied: another user's read and write of my pins, from any client", async () => {
    await seed({ [user()]: { householdId: HOME, pinned: [A] } });
    const bob = h.connect(env, BOB);
    for (const client of h.CLIENT_NAMES) {
        await assertFails(bob[client].doc(user()).get());
        await assertFails(
            bob[client].collection("users").where("pinned", "array-contains", A).get(),
        );
        await assertFails(bob[client].doc(user()).update(add(B)));
        await assertFails(bob[client].doc(user()).update(remove(A)));
    }
});

test.each<[string, string | null, object]>([
    ["moves to a household I am no member of", null, { householdId: AWAY }],
    ["moves from one household to another", HOME, { householdId: AWAY }],
    ["clears the household I am a member of", HOME, { householdId: null }],
    ["drops householdId", null, { householdId: FieldValue.delete() }],
    ["adds an unknown field", null, { role: "owner" }],
    ["sets a blank name", null, { name: " " }],
])("denied: a pin that also %s", async (_what, householdId, data) => {
    await seed({ [user()]: { householdId, pinned: [A] } });
    await assertFails(dbs.verified.doc(user()).update({ ...add(B), ...data }));
    await assertSucceeds(dbs.verified.doc(user()).update(add(B)));
});

// N2: update(), never set(merge), so a pin sent late does not bring back a deleted account's document.
test("denied: a pin when there is no users doc, and there is none after it", async () => {
    await assertFails(dbs.verified.doc(user()).update(add(A)));
    expect(await stored()).toBeUndefined();
});

// N10: today's app knows no pins; its writes to the users doc, each as it sends them, keep them.
describe("an older app's write, with pins stored, is allowed and keeps them", () => {
    const pinned = [A, B];

    test.each<[string, (mine: ReturnType<h.Db["doc"]>) => Promise<void>]>([
        ["a rename (update)", (mine) => mine.update({ name: "Ann" })],
        ["the name step (a merged set)", (mine) => mine.set({ name: "Ann" }, { merge: true })],
    ])("%s", async (_what, write) => {
        await seed({ [user()]: { householdId: HOME, name: "Alice", pinned } });
        await assertSucceeds(write(dbs.verified.doc(user())));
        expect(await stored()).toEqual({ householdId: HOME, name: "Ann", pinned });
    });

    test("create household", async () => {
        await seed({ [user()]: { householdId: null, pinned } });
        const batch = dbs.verified.batch();
        const now = FieldValue.serverTimestamp();
        batch.set(dbs.verified.doc(`households/${NEW}`), {
            ...{ name: "New", createdBy: h.UID, createdAt: now, ownerUid: h.UID, deleted: false },
        });
        const owner = { role: "owner", displayName: "Alice", joinedAt: now };
        batch.set(dbs.verified.doc(member(NEW)), owner);
        batch.update(dbs.verified.doc(user()), { householdId: NEW });
        await assertSucceeds(batch.commit());
        expect(await stored()).toEqual({ householdId: NEW, pinned });
    });

    test("leave, then join again", async () => {
        await seed({ [user()]: { householdId: HOME, pinned } });
        const leave = dbs.verified.batch();
        leave.delete(dbs.verified.doc(member(HOME)));
        leave.update(dbs.verified.doc(user()), { householdId: null });
        await assertSucceeds(leave.commit());
        expect(await stored()).toEqual({ householdId: null, pinned });

        const join = dbs.verified.batch();
        const joinedAt = FieldValue.serverTimestamp();
        join.set(dbs.verified.doc(member(HOME)), {
            ...{ role: "member", displayName: "Alice", joinedAt, viaInvite: CODE },
        });
        join.delete(dbs.verified.doc(`invites/${CODE}`));
        join.update(dbs.verified.doc(user()), { householdId: HOME });
        await assertSucceeds(join.commit());
        expect(await stored()).toEqual({ householdId: HOME, pinned });
    });

    test("the account's delete takes them with it", async () => {
        await seed({ [user()]: { householdId: null, pinned } });
        await assertSucceeds(dbs.verified.doc(user()).delete());
        expect(await stored()).toBeUndefined();
    });
});
