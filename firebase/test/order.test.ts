import {
    assertFails,
    initializeTestEnvironment,
    type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import firebase from "firebase/compat/app";
import * as h from "./harness";

// M2-270.2 (PLAN 3.1 Update list shape 5, Order of a list; M2.md section 9: K7, K8, K10, K12, K14, K19): the
// people of Update list start My order once, in one batch: sort HAND on the list and the document order/hand
// with every item's id. Afterwards sort changes alone, both ways, and a move (M2-270.2.1) changes only places.
// The document is read by whoever reads the list and deleted only while the list is deleting. Each test seeds
// its world with rules off; every allow test goes through h.verifiedOnly.
// trace: M2-270.2 ITEM-08.2 ITEM-08.3 ITEM-08.12
// trace: M2-270.2.1 ITEM-08.4 ITEM-08.9 ITEM-08.12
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

// The world of list-delete.test.ts: alice and carol are plain members of HOME, bob its owner; eve owns AWAY;
// rita was removed from HOME; dan's member doc is still in tom's tombstone TOMB.
const [ALICE, BOB, CAROL, EVE] = [h.UID, "bob", "carol", "eve"];
const [RITA, DAN, TOM] = ["rita", "dan", "tom"];
const [HOME, AWAY, TOMB] = ["household00000000001", "household00000000002", "household00000000003"];
const T0 = new Date(0);
const { FieldValue, FieldPath } = firebase.firestore;
const NOW = FieldValue.serverTimestamp();
const GONE = FieldValue.delete();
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
    tomShared: list(TOM, TOMB), // not yet unshared after the soft delete
};
const listDoc = (lid: string): string => `lists/${lid}`;
const orderDoc = (lid: string): string => `lists/${lid}/order/hand`;

// Two item ids, I2 with a digit first, so its place needs a FieldPath; and `many(n)`: n different ones.
const [I1, I2] = ["Vt7KpX3sNy5HdJ1wGe9A", "2bQfM6zUr8LcS4kTa0EW"];
const many = (n: number): string[] =>
    Array.from({ length: n }, (_v, i) => `P${String(i).padStart(19, "0")}`);
const placesOf = (n: number): Fields => Object.fromEntries(many(n).map((iid) => [iid, "G001V"]));
const START: Fields = { start: I1 + I2, startedAt: NOW, placed: {} };
const STORED: Fields = { start: I1 + I2, startedAt: T0, placed: { [I1]: "G" } };
const HAND: Fields = { sort: "HAND", updatedAt: NOW };

const start =
    (lid: string, order: Fields = START, sort: Fields | null = HAND): Request =>
    async (db) => {
        const batch = db.batch();
        batch.set(db.doc(orderDoc(lid)), order);
        if (sort !== null) batch.update(db.doc(listDoc(lid)), sort);
        await batch.commit();
    };
const choose =
    (lid: string, data: Fields = HAND): Request =>
    (db) =>
        db.doc(listDoc(lid)).update(data);
// A move, as the app sends it (K10): an update() of placed.<item id>, one or several places.
const move =
    (lid: string, ...places: [string, unknown][]): Request =>
    (db) => {
        const [first = [I1, "V"], ...rest] = places;
        const more = rest.flatMap(([iid, place]) => [new FieldPath("placed", iid), place]);
        return db.doc(orderDoc(lid)).update(new FieldPath("placed", first[0]), first[1], ...more);
    };
const change =
    (lid: string, data: Fields): Request =>
    (db) =>
        db.doc(orderDoc(lid)).update(data);
const read =
    (lid: string): Request =>
    (db) =>
        db.doc(orderDoc(lid)).get();
const drop =
    (lid: string): Request =>
    (db) =>
        db.doc(orderDoc(lid)).delete();

async function seed(docs: Record<string, Fields>): Promise<void> {
    await env.withSecurityRulesDisabled(async (admin) => {
        for (const [p, data] of Object.entries(docs)) await admin.firestore().doc(p).set(data);
    });
}
// Every list with `fields` too; and in My order, as after a start, with `order` as its document, if any.
type State = (fields?: Fields) => Promise<void>;
const lists: State = (fields = {}) =>
    seed(
        Object.fromEntries(
            Object.entries(LISTS).map(([lid, l]) => [listDoc(lid), { ...l, ...fields }]),
        ),
    );
async function started(fields: Fields = {}, order: Fields | null = STORED): Promise<void> {
    await lists({ sort: "HAND", ...fields });
    await env.withSecurityRulesDisabled(async (admin) => {
        for (const doc of Object.keys(LISTS).map((lid) => admin.firestore().doc(orderDoc(lid))))
            await (order === null ? doc.delete() : doc.set(order));
    });
}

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
    });
    await lists();
});

const PEOPLE: [string, string, string][] = [
    ["the creator", ALICE, "alicePrivate"],
    ["a plain member", CAROL, "aliceShared"],
    ["the household's owner", BOB, "aliceShared"],
];
const OTHERS: [string, string, string][] = [
    ["a stranger", EVE, "aliceShared"],
    ["a former member", RITA, "aliceShared"],
    ["a member of the creator's household, on a private list", CAROL, "alicePrivate"],
];

describe("Start My order", () => {
    test.each(PEOPLE)("verified only: by %s", async (_what, uid, lid) => {
        await h.verifiedOnly(c(uid), start(lid));
    });

    test.each<[string, string]>([
        ["no ids, for an empty list", ""],
        ["exactly 2,000 ids", many(2000).join("")],
    ])("verified only: with %s", async (_what, ids) => {
        await h.verifiedOnly(c(CAROL), start("aliceShared", { ...START, start: ids }));
    });

    test.each<[string, Fields]>([
        ["2,001 ids", { ...START, start: many(2001).join("") }],
        ["an id of 19 characters", { ...START, start: I1.slice(1) }],
        ["an id of 21 characters", { ...START, start: `${I1}x` }],
        ["an id with a _", { ...START, start: `${I1.slice(1)}_` }],
        ["the ids in a list, not a text", { ...START, start: [I1, I2] }],
        ["startedAt not the request time", { ...START, startedAt: T0 }],
        ["a place", { ...START, placed: { [I1]: "V" } }],
        ["places that are no map", { ...START, placed: [] }],
        ["another key", { ...START, by: CAROL }],
        ["no start", { startedAt: NOW, placed: {} }],
        ["no startedAt", { start: I1, placed: {} }],
        ["no places", { start: I1, startedAt: NOW }],
    ])("denied: with %s", async (_what, order) => {
        await assertFails(start("aliceShared", order)(c(CAROL).verified));
    });

    // A document without sort would refuse every later start, so the list must say HAND after the batch.
    test.each<[string, Request]>([
        ["sort without the document", choose("aliceShared")],
        ["today's order without the document", choose("aliceShared", { ...HAND, sort: "KIND" })],
        ["the document without sort", start("aliceShared", START, null)],
        ["the document with today's order", start("aliceShared", START, { ...HAND, sort: "KIND" })],
    ])("denied: %s", async (_what, request) => {
        await assertFails(request(c(CAROL).verified));
    });

    // Two phones start at the same time (K8): the second is refused, also with the same ids, and also once
    // the others have gone back to today's order.
    test.each([
        ["HAND", I1 + I2],
        ["HAND", I2 + I1],
        ["KIND", I2 + I1],
    ])("denied: a second start, on a list in %s, with %s", async (sort, ids) => {
        await started({ sort });
        await assertFails(start("aliceShared", { ...START, start: ids })(c(CAROL).verified));
        await assertFails(start("aliceShared", { ...START, start: ids }, null)(c(CAROL).verified));
    });

    test("denied: a new list that has a sort", async () => {
        const data = { ...list(ALICE, null), createdAt: NOW, updatedAt: NOW, itemCount: 0 };
        const create: Request = (db) => db.doc(listDoc(I1)).set({ ...data, sort: "KIND" });
        await assertFails(create(c(ALICE).verified));
        await h.verifiedOnly(c(ALICE), (db) => db.doc(listDoc(I1)).set(data));
    });
});

describe("Choose the order again", () => {
    beforeEach(() => started());

    test.each(PEOPLE)("verified only: %s, today's and back", async (_what, uid, lid) => {
        await h.verifiedOnly(c(uid), choose(lid, { sort: "KIND", updatedAt: NOW }));
        await h.verifiedOnly(c(uid), choose(lid));
    });

    test.each<[string, Fields]>([
        ["another value", { ...HAND, sort: "NAME" }],
        ["a sort that is no text", { ...HAND, sort: true }],
        ["sort taken away", { ...HAND, sort: GONE }],
        ["no updatedAt", { sort: "KIND" }],
        ["updatedAt not the request time", { sort: "KIND", updatedAt: T0 }],
        ["a rename", { ...HAND, sort: "KIND", name: "Food" }],
        ["the flag", { ...HAND, sort: "KIND", deleting: true }],
        ["the sharing", { ...HAND, sort: "KIND", sharedWith: null }],
        ["a count", { ...HAND, sort: "KIND", itemCount: 3 }],
        ["another creator", { ...HAND, sort: "KIND", createdBy: CAROL }],
    ])("denied: sort with %s", async (_what, data) => {
        await assertFails(choose("aliceShared", data)(c(CAROL).verified));
    });

    // A raised schemaVersion would make the shared list read-only in everyone's app.
    // trace: M2-348
    test("denied: sort with another schemaVersion; allowed without it", async () => {
        const data: Fields = { ...HAND, sort: "KIND" };
        await assertFails(choose("aliceShared", { ...data, schemaVersion: 2 })(c(CAROL).verified));
        await h.verifiedOnly(c(CAROL), choose("aliceShared", data));
    });
});

describe("Move an item", () => {
    beforeEach(() => started());

    test.each(PEOPLE)("verified only: by %s", async (_what, uid, lid) => {
        await h.verifiedOnly(c(uid), move(lid));
    });

    test.each<[string, [string, unknown][]]>([
        ["an id that starts with a digit", [[I2, "G001V"]]],
        [
            "two places in one write",
            [
                [I1, "Fz"],
                [I2, "0001"],
            ],
        ],
        ["the only place taken out", [[I1, GONE]]],
        ["a place of 50 characters", [[I1, `${"0".repeat(49)}1`]]],
        [
            "two places of 50 characters",
            [
                [I1, "1".repeat(50)],
                [I2, "1".repeat(50)],
            ],
        ],
    ])("verified only: %s", async (_what, places) => {
        await h.verifiedOnly(c(CAROL), move("aliceShared", ...places));
    });

    // Someone else went back to today's order meanwhile: My order is kept for next time (K7).
    test("verified only: on a list back in today's order", async () => {
        await started({ sort: "KIND" });
        await h.verifiedOnly(c(CAROL), move("aliceShared"));
    });

    // K10: moves of two items both stay; of two moves of one item the last to arrive wins.
    test("verified only: two people's moves", async () => {
        await h.verifiedOnly(c(CAROL), move("aliceShared", [I1, "V"]));
        await h.verifiedOnly(c(BOB), move("aliceShared", [I2, "W"]));
        await h.verifiedOnly(c(ALICE), move("aliceShared", [I1, "X"]));
        const order = await c(ALICE).verified.doc(orderDoc("aliceShared")).get();
        expect(order.get("placed")).toEqual({ [I1]: "X", [I2]: "W" });
    });

    test("verified only: the 4,000th place; denied: the 4,001st", async () => {
        await started({}, { ...STORED, placed: placesOf(3999) });
        await h.verifiedOnly(c(CAROL), move("aliceShared"));
        await assertFails(move("aliceShared", [I2, "V"])(c(CAROL).verified));
    });

    test.each<[string, Request]>([
        ["an empty place", move("aliceShared", [I1, ""])],
        ["a place of 51 characters", move("aliceShared", [I1, "1".repeat(51)])],
        ["a second place of 51 characters", move("aliceShared", [I2, "V"], [I1, "1".repeat(51)])],
        ["a first place of 51 characters", move("aliceShared", [I2, "1".repeat(51)], [I1, "V"])],
        ["two places in one entry", move("aliceShared", [I1, "V,W"])],
        ["10,000 places in one entry", move("aliceShared", [I1, "V,".repeat(9999) + "V"])],
        ["a good place and one with a space", move("aliceShared", [I2, "V"], [I1, "V V"])],
        ["two places in one entry and an empty one", move("aliceShared", [I2, "V,W"], [I1, ""])],
        ["a place that ends in 0", move("aliceShared", [I1, "V0"])],
        ["a place with a space", move("aliceShared", [I1, "V V"])],
        ["a good place and a bad one", move("aliceShared", [I1, "V"], [I2, "V0"])],
        ["a bad place and a good one", move("aliceShared", [I1, "V0"], [I2, "V"])],
        ["a place of an id of 19 characters", move("aliceShared", [I1.slice(1), "V"])],
        ["a place of an id of 21 characters", move("aliceShared", [`${I1}x`, "V"])],
        ["a place of an id with a _", move("aliceShared", [`${I1.slice(1)}_`, "V"])],
        ["ids of 19 and 21 characters", move("aliceShared", [I1.slice(1), "V"], [`${I2}x`, "V"])],
        ["an id with a - before a good one", move("aliceShared", [`-${I1.slice(1)}`, "V"])],
        ["a place of two ids in one", move("aliceShared", [`${I1},${I2}`, "V"])],
        ["places that are a text", change("aliceShared", { placed: "V" })],
        ["places that are an empty text", change("aliceShared", { placed: "" })],
        ["places that are an empty list", change("aliceShared", { placed: [] })],
        ["the places taken away", change("aliceShared", { placed: GONE })],
        ["start changed", change("aliceShared", { start: I1 })],
        ["startedAt changed", change("aliceShared", { startedAt: NOW })],
        ["another key", change("aliceShared", { by: CAROL })],
    ])("denied: %s", async (_what, request) => {
        await assertFails(request(c(CAROL).verified));
    });
});

describe("Read and delete the order", () => {
    beforeEach(() => started());

    test.each(PEOPLE)("verified only: %s reads it", async (_what, uid, lid) => {
        await h.verifiedOnly(c(uid), read(lid));
    });

    test("denied: a query of the order documents", async () => {
        await assertFails(c(ALICE).verified.collection("lists/alicePrivate/order").get());
        await assertFails(c(ALICE).verified.collectionGroup("order").get());
    });

    test.each(PEOPLE)("verified only: %s deletes it with the list", async (_what, uid, lid) => {
        await started({ deleting: true });
        await h.verifiedOnly(c(uid), async (db) => {
            const batch = db.batch().delete(db.doc(orderDoc(lid)));
            await batch.delete(db.doc(listDoc(lid))).commit();
        });
    });

    test("verified only: the delete of none, while the list is deleting", async () => {
        await started({ deleting: true }, null);
        await h.verifiedOnly(c(CAROL), drop("aliceShared"));
    });

    test("denied: its delete, by the creator, while the list is not deleting", async () => {
        await assertFails(drop("alicePrivate")(c(ALICE).verified));
    });
});

// Who may not: each request is one that PEOPLE may send in the same state of the list. The document of a start
// alone, on a list that says HAND and has none (no app leaves one so), isolates the document's own rule from
// the list's, which denies the rest of a start.
const REQUESTS: [string, State, (lid: string) => Request][] = [
    ["start", lists, (lid) => start(lid)],
    ["start's document", (fields) => started(fields, null), (lid) => start(lid, START, null)],
    ["sort", started, (lid) => choose(lid, { sort: "KIND", updatedAt: NOW })],
    ["move", started, (lid) => move(lid)],
    ["read", started, read],
    ["delete", (fields) => started({ deleting: true, ...fields }), drop],
];
describe.each(REQUESTS)("The %s", (what, state, request) => {
    beforeEach(() => state());

    test.each(OTHERS)("denied: by %s", async (_what, uid, lid) => {
        await assertFails(request(lid)(c(uid).verified));
    });

    test("denied: by a tombstone member; allowed once the household is live", async () => {
        await assertFails(request("tomShared")(c(DAN).verified));
        await seed({ [`households/${TOMB}`]: household(TOM, false) });
        await h.verifiedOnly(c(DAN), request("tomShared"));
    });

    test("denied: on a list that is gone", async () => {
        await env.withSecurityRulesDisabled((admin) =>
            admin.firestore().doc(listDoc("alicePrivate")).delete(),
        );
        await assertFails(request("alicePrivate")(c(ALICE).verified));
    });

    const flagged = what === "read" || what === "delete" ? "allowed" : "denied";
    test(`${flagged}: while the list is deleting`, async () => {
        await state({ deleting: true });
        if (flagged === "denied") await assertFails(request("aliceShared")(c(CAROL).verified));
        else await h.verifiedOnly(c(CAROL), request("aliceShared"));
    });
});
