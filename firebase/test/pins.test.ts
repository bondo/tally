import {
    assertFails,
    assertSucceeds,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";

// trace: M2-197 LIST-05.3 LIST-05.7
// trace: M2-199 LIST-06.6
// M2-197, my pinned lists, and M2-199, my archived ones (PLAN 3.1, M2.md N1 to N3, N13): `pinned` and
// `archived` in the caller's own users doc, each optional, a list of at most 500 auto-ids. The app sends one
// id by arrayUnion or arrayRemove; the rules see the whole list after it. The own users doc needs no
// verified email, so no test here is verifiedOnly.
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
// Every test of one of the two runs for the other too: "a pin" is then an archive mark.
const FIELDS = ["pinned", "archived"] as const;
type Field = (typeof FIELDS)[number];
type Change = (field: Field) => object;
const add =
    (...ids: unknown[]): Change =>
    (field) => ({ [field]: FieldValue.arrayUnion(...ids) });
const remove =
    (...ids: unknown[]): Change =>
    (field) => ({ [field]: FieldValue.arrayRemove(...ids) });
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
    describe.each(
        FIELDS.flatMap((field): [Field, string, string | null][] => [
            [field, "in a household", HOME],
            [field, "in no household", null],
        ]),
    )("%s, %s", (field, _where, householdId) => {
        test.each<[string, string[] | undefined, Change, string[]]>([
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
            await seed({ [user()]: { ...rest, ...(before && { [field]: before }) } });
            await assertSucceeds(dbs.verified.doc(user()).update(data(field)));
            expect(await stored()).toEqual({ ...rest, [field]: after });
        });
    });

    test.each(FIELDS)("allowed: %s before the email is verified, as the name", async (field) => {
        await seed({ [user()]: { householdId: null } });
        await assertSucceeds(dbs.unverified.doc(user()).update(add(A)(field)));
    });

    test.each(FIELDS)("allowed: exactly 500 %s, in a create and an update", async (field) => {
        const mine = dbs.verified.doc(user());
        await assertSucceeds(mine.set({ householdId: null, [field]: ids(500) }));
        await assertSucceeds(mine.update({ [field]: ids(500).reverse() }));
    });

    test("allowed: my own read of them", async () => {
        const mine = { householdId: HOME, pinned: [A], archived: [B] };
        await seed({ [user()]: mine });
        expect((await dbs.verified.doc(user()).get()).data()).toEqual(mine);
    });
});

// LIST-05.7: the server's half of the limit; the app refuses the 501st before it sends it (N9).
test.each(FIELDS)("denied: the 501st %s, by arrayUnion; they stay as they were", async (field) => {
    await seed({ [user()]: { householdId: null, [field]: ids(500) } });
    await assertFails(dbs.verified.doc(user()).update(add(A)(field)));
    expect(await stored()).toEqual({ householdId: null, [field]: ids(500) });
});

// N13: archiving a list takes its pin off in the same write; "Bring back" does not restore the pin, and takes off one that
// a second phone left (M2-199.1.2.1).
describe("archive and bring back", () => {
    const archive = (lid: string): object => ({
        ...add(lid)("archived"),
        ...remove(lid)("pinned"),
    });
    const bringBack = (lid: string): object => ({
        ...remove(lid)("archived"),
        ...remove(lid)("pinned"),
    });

    test.each<[string, object, object, object]>([
        ["a pinned list", { pinned: [A, B] }, archive(A), { pinned: [B], archived: [A] }],
        ["the only pinned list", { pinned: [A] }, archive(A), { pinned: [], archived: [A] }],
        ["a list with no pin", { pinned: [B] }, archive(A), { pinned: [B], archived: [A] }],
        ["the first mark of any kind", {}, archive(A), { pinned: [], archived: [A] }],
        [
            "the 500th archived, with 500 pins",
            { pinned: [...ids(499), A], archived: ids(499) },
            archive(A),
            { pinned: ids(499), archived: [...ids(499), A] },
        ],
        [
            "the 500th archived, with 500 other pins, so both lists are full",
            { pinned: ids(500), archived: ids(499) },
            archive(A),
            { pinned: ids(500), archived: [...ids(499), A] },
        ],
        [
            "a list brought back",
            { pinned: [B], archived: [A, C] },
            bringBack(A),
            { pinned: [B], archived: [C] },
        ],
        [
            "a list brought back that is pinned too",
            { pinned: [A, B], archived: [A, C] },
            bringBack(A),
            { pinned: [B], archived: [C] },
        ],
        // Two phones can leave both marks; the app lets archived win, the rules allow it.
        [
            "a pin on an archived list",
            { archived: [A] },
            add(A)("pinned"),
            { pinned: [A], archived: [A] },
        ],
    ])("allowed: %s", async (_what, before, data, after) => {
        await seed({ [user()]: { householdId: HOME, ...before } });
        await assertSucceeds(dbs.verified.doc(user()).update(data));
        expect(await stored()).toEqual({ householdId: HOME, ...after });
    });

    test("denied: the 501st archived; the pin it would take off stays", async () => {
        const mine = { householdId: null, pinned: [A], archived: ids(500) };
        await seed({ [user()]: mine });
        await assertFails(dbs.verified.doc(user()).update(archive(A)));
        expect(await stored()).toEqual(mine);
    });

    test.each<[string, object]>([
        ["archived", { pinned: [B], archived: [A.slice(1)] }],
        ["pinned", { pinned: [B.slice(1)], archived: [A] }],
    ])("denied: one write of both in which only %s is wrong", async (_which, data) => {
        await seed({ [user()]: { householdId: null, pinned: [A] } });
        await assertFails(dbs.verified.doc(user()).update(data));
        await assertSucceeds(dbs.verified.doc(user()).update({ pinned: [B], archived: [A] }));
    });
});

// Each value in an update of a users doc and in a create of one. The text of 20 characters and the
// empty map have the size of a valid list; two ids in one entry have the characters of one.
describe.each(
    FIELDS.flatMap((field): [Field, string][] => [
        [field, "update"],
        [field, "create"],
    ]),
)("denied, %s in an %s:", (field, op) => {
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
    ])("%s", async (_what, value) => {
        const doc = dbs.verified.doc(user());
        if (op === "update") await seed({ [user()]: { householdId: null, [field]: [C] } });
        const data = { [field]: value };
        await assertFails(
            op === "update" ? doc.update(data) : doc.set({ householdId: null, ...data }),
        );
    });
});

// LIST-05.3: nobody but me sees or changes my pins, not even the owner of my household.
test.each(FIELDS)("denied: another user's read and write of my %s, any client", async (field) => {
    await seed({ [user()]: { householdId: HOME, [field]: [A] } });
    const bob = h.connect(env, BOB);
    for (const client of h.CLIENT_NAMES) {
        await assertFails(bob[client].doc(user()).get());
        await assertFails(bob[client].collection("users").where(field, "array-contains", A).get());
        await assertFails(bob[client].doc(user()).update(add(B)(field)));
        await assertFails(bob[client].doc(user()).update(remove(A)(field)));
    }
});

describe.each(FIELDS)("%s", (field) => {
    test.each<[string, string | null, object]>([
        ["moves to a household I am no member of", null, { householdId: AWAY }],
        ["moves from one household to another", HOME, { householdId: AWAY }],
        ["clears the household I am a member of", HOME, { householdId: null }],
        ["drops householdId", null, { householdId: FieldValue.delete() }],
        ["adds an unknown field", null, { role: "owner" }],
        ["sets a blank name", null, { name: " " }],
    ])("denied: a pin that also %s", async (_what, householdId, data) => {
        await seed({ [user()]: { householdId, [field]: [A] } });
        await assertFails(dbs.verified.doc(user()).update({ ...add(B)(field), ...data }));
        await assertSucceeds(dbs.verified.doc(user()).update(add(B)(field)));
    });
});

// N2: update(), never set(merge), so a pin sent late does not bring back a deleted account's document.
test.each(FIELDS)("denied: %s when there is no users doc, and none after it", async (field) => {
    await assertFails(dbs.verified.doc(user()).update(add(A)(field)));
    expect(await stored()).toBeUndefined();
});

// N10: an app from before these fields knows neither; its writes to the users doc, each as it
// sends them, keep them.
describe("an older app's write, with pins and archived lists stored, is allowed and keeps them", () => {
    const mine = { pinned: [A, B], archived: [C] };

    test.each<[string, (doc: ReturnType<h.Db["doc"]>) => Promise<void>]>([
        ["a rename (update)", (doc) => doc.update({ name: "Ann" })],
        ["the name step (a merged set)", (doc) => doc.set({ name: "Ann" }, { merge: true })],
    ])("%s", async (_what, write) => {
        await seed({ [user()]: { householdId: HOME, name: "Alice", ...mine } });
        await assertSucceeds(write(dbs.verified.doc(user())));
        expect(await stored()).toEqual({ householdId: HOME, name: "Ann", ...mine });
    });

    test("create household", async () => {
        await seed({ [user()]: { householdId: null, ...mine } });
        const batch = dbs.verified.batch();
        const now = FieldValue.serverTimestamp();
        batch.set(dbs.verified.doc(`households/${NEW}`), {
            ...{ name: "New", createdBy: h.UID, createdAt: now, ownerUid: h.UID, deleted: false },
        });
        const owner = { role: "owner", displayName: "Alice", joinedAt: now };
        batch.set(dbs.verified.doc(member(NEW)), owner);
        batch.update(dbs.verified.doc(user()), { householdId: NEW });
        await assertSucceeds(batch.commit());
        expect(await stored()).toEqual({ householdId: NEW, ...mine });
    });

    test("leave, then join again", async () => {
        await seed({ [user()]: { householdId: HOME, ...mine } });
        const leave = dbs.verified.batch();
        leave.delete(dbs.verified.doc(member(HOME)));
        leave.update(dbs.verified.doc(user()), { householdId: null });
        await assertSucceeds(leave.commit());
        expect(await stored()).toEqual({ householdId: null, ...mine });

        const join = dbs.verified.batch();
        const joinedAt = FieldValue.serverTimestamp();
        join.set(dbs.verified.doc(member(HOME)), {
            ...{ role: "member", displayName: "Alice", joinedAt, viaInvite: CODE },
        });
        join.delete(dbs.verified.doc(`invites/${CODE}`));
        join.update(dbs.verified.doc(user()), { householdId: HOME });
        await assertSucceeds(join.commit());
        expect(await stored()).toEqual({ householdId: HOME, ...mine });
    });

    test("the account's delete takes them with it", async () => {
        await seed({ [user()]: { householdId: null, ...mine } });
        await assertSucceeds(dbs.verified.doc(user()).delete());
        expect(await stored()).toBeUndefined();
    });
});
