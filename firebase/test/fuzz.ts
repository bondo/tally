import { initializeTestEnvironment } from "@firebase/rules-unit-testing";
import * as fc from "fast-check";
import firebase from "firebase/compat/app";
import * as h from "./harness";
import * as m from "./model";

// The rules fuzz (M1-06, P17): random cases (a world seeded with rules off, a caller, a request)
// sent to the emulator and to the reference model (model.ts), which must agree. A case is a
// template's n-th variant (n = 0: its base case, which PLAN 3.1 allows in a minimal world; an
// extension point's once its task adds the row), a few generic tweaks, each of one write, document
// or the caller, so most cases sit next to a rule's boundary, and a random background. A new row
// needs only its template.
const [ALICE, BOB, CAROL, DAN] = ["alice", "bob", "carol", "dan"];
const UIDS = [ALICE, BOB, CAROL, DAN];
// Firestore auto-ids (P3), and ids that are not: 19 and 21 characters, a `_`, a `-`.
const [H1, H2, H3] = ["Kq3ZtW9xLm2RbV7nPc4D", "Pz8YwV2nQs5TxK1mRc7B", "Mx4UvB6tRw9QaZ3nLk2C"];
const HIDS = [H1, H2, H3, H1.slice(1), `${H1}x`, `${H1.slice(1)}_`, `${H1.slice(1)}-`];
const CODE = `${H1}_${"s".repeat(22)}`;
const CODE2 = CODE.replace(H1, H2); // an invite to dan's tombstone in the read world
const CODE3 = `${H1}_${"t".repeat(22)}`; // another of carol's invites, in the join
// The codes of the id and rename tweaks: P3's, and with a secret of 21 or 23 characters or a `.`.
const CODES = [CODE, CODE2, CODE.slice(0, -1), `${CODE}s`, `${CODE.slice(0, -1)}.`];

type Op = m.Write["op"];
type Draft = { world: Map<string, m.Doc>; caller: m.Caller; writes: m.Write[]; read?: m.Request };
const set = (path: string, data: m.Doc): m.Write => ({ op: "set", path, data });
const up = (path: string, data: m.Doc): m.Write => ({ op: "update", path, data });
const del = (path: string): m.Write => ({ op: "delete", path, data: {} });
const draft = (uid: string, world: Record<string, m.Doc>, ...writes: m.Write[]): Draft => ({
    world: new Map(Object.entries(world)),
    caller: { uid, auth: "verified" },
    writes,
});

// bob's live household with his member doc, and carol's; the base docs of a create and a join.
const LIVE = { name: "Home", createdBy: BOB, createdAt: m.T0, ownerUid: BOB, deleted: false };
const MEMBER = { role: "member", displayName: "Name", joinedAt: m.T0 };
const HOME = { [m.household(H1)]: LIVE, [m.member(H1, BOB)]: { ...MEMBER, role: "owner" } };
const CAROLS = { ...HOME, [m.member(H1, CAROL)]: MEMBER };
const NEW: m.Doc = { ...LIVE, createdBy: ALICE, createdAt: m.NOW, ownerUid: ALICE };
const OWNER: m.Doc = { role: "owner", displayName: "Ann", joinedAt: m.NOW };
const LATER = new Date("2999-01-01T00:00:00Z"); // after any request time: an unexpired invite
const [SOON, LATE] = [new Date(Date.now() + 6 * 86_400_000), new Date(Date.now() + 8 * 86_400_000)];
const INVITE = { householdId: H1, householdName: "Home", createdBy: CAROL, expiresAt: LATER };
const ASKED: m.Doc = { ...INVITE, createdAt: m.NOW, expiresAt: SOON }; // carol's invite create
// The invite cap (M2-15): a window opened an hour before the run, live throughout it; the hash of
// carol's invite.
const OPENED = new Date(Date.now() - 3_600_000);
const [HASH, HASH3] = [m.countedInvite(CODE), m.countedInvite(CODE3)];
// The invite readers: each user with a verified email, and bob without one.
const UNVERIFIED: m.Caller = { uid: BOB, auth: "unverified" };
const JOINED: m.Doc[] = [{}, {}, {}, {}, { role: "owner" }, { joinedAt: m.T0 }, { color: 1 }];
const READERS = [...UIDS.map((uid): m.Caller => ({ uid, auth: "verified" })), UNVERIFIED];
const points = (householdId: string | null): m.Doc => ({ householdId });
// For reads: bob's household with carol (alice, removed, still names it) and dan's tombstone (his
// member doc not yet cleaned up, M1-95), with an invite to each.
const TOMB = { ...LIVE, ownerUid: DAN, name: "", deleted: true };
const SEEN = {
    ...CAROLS,
    [m.user(CAROL)]: points(H1),
    [m.household(H2)]: TOMB,
    [m.member(H2, DAN)]: { ...MEMBER, role: "owner" },
    [m.user(DAN)]: points(H2),
    [m.user(ALICE)]: points(H1),
    [`invites/${CODE}`]: INVITE,
    [`invites/${CODE2}`]: { ...INVITE, householdId: H2 },
};

// Lists (M2-07, M2-08), in the read world: alice's private list, bob's shared with his H1 and
// with dan's tombstone H2, and her new one. Their ids are auto-ids (P3, L3), so the id tweak tries
// the bounds of HIDS.
const [L1, L2, L3] = [H3, H2, H1];
const list = (lid: string): string => `lists/${lid}`;
// carol's stored pins (M2-197), and `n` different list ids.
const PINS = [L1, L2];
const many = (n: number): string[] =>
    Array.from({ length: n }, (_v, i) => `P${String(i).padStart(19, "0")}`);
const STORED_LIST: m.Doc = {
    kind: "PLAIN",
    name: "Food",
    createdBy: ALICE,
    sharedWith: null,
    schemaVersion: 1,
    createdAt: m.T0,
    updatedAt: m.T0,
    itemCount: 2,
    haveCount: 1,
};
const NEW_LIST: m.Doc = {
    ...STORED_LIST,
    createdAt: m.NOW,
    updatedAt: m.NOW,
    itemCount: 0,
    haveCount: 0,
};
const LISTED = {
    ...SEEN,
    [list(L1)]: STORED_LIST,
    [list(L2)]: { ...STORED_LIST, createdBy: BOB, sharedWith: H1 },
    [list(L3)]: { ...STORED_LIST, createdBy: BOB, sharedWith: H2 },
};
const [EIGHTY, EIGHTY_ONE] = ["\u{1F3E0}".repeat(80), "a".repeat(81)]; // L1's bound, non-BMP
// The list reads: each list, and queries without a filter, on createdBy (alice's, bob's), kind or
// sharedWith (H1, H2).
const LIST_READS: m.Request[] = [
    ...[L1, L2, L3].map((lid) => ({ op: "get" as const, path: list(lid) })),
    ...Array.of<m.Doc>(
        {},
        { createdBy: ALICE },
        { createdBy: BOB },
        { kind: "PLAIN" },
        { sharedWith: H1 },
        { sharedWith: H2 },
    ).map((where) => ({ op: "list" as const, path: "lists", where })),
];

// Items (M2-09), in the list world: one in each list, L2 a collection, each list naming it as its
// last counted item (M2-10); the item reads get each list's or query its items.
// Their ids are auto-ids (#996), so the id tweaks try the bounds of IIDS.
const [I1, I2] = ["Vt7KpX3sNy5HdJ1wGe9A", "Wb2QfM6zUr8LcS4kTa0E"];
const [I3, I9] = ["Yh5GnC1vPj7RxD3mZo6F", "Bk8ZsE4tWq2NuA9yLi7J"];
const IIDS = [I1, I2, I1.slice(1), `${I1}x`, `${I1.slice(1)}_`, `${I1.slice(1)}-`];
const item = (lid: string, iid = I1): string => `${list(lid)}/items/${iid}`;
const STORED_ITEM: m.Doc = {
    ...{ name: "Milk", have: false, createdBy: ALICE, createdAt: m.T0 },
    ...{ updatedAt: m.T0, updatedBy: ALICE },
};
const ITEMED = {
    ...LISTED,
    ...Object.fromEntries(
        [L1, L2, L3].map((lid) => {
            const kind = lid === L2 ? "COLLECTION" : "PLAIN";
            return [list(lid), { ...LISTED[list(lid)], kind, countedItem: I1 }];
        }),
    ),
    ...Object.fromEntries([L1, L2, L3].map((lid) => [item(lid), STORED_ITEM])),
};
const ITEM_READS: m.Request[] = [L1, L2, L3].flatMap((lid) => [
    { op: "get" as const, path: item(lid) },
    { op: "list" as const, path: `${list(lid)}/items` },
]);
const MAX_YEAR = new Date().getUTCFullYear() + 50;
// The callers of an item write by n % 4: carol, a member, in bob's shared L2 (the base case);
// alice, removed from H1, there (1); alice in her private L1 (2); dan in L3, under his tombstone (3).
const [WRITERS, WRITTEN] = [
    [CAROL, ALICE, ALICE, DAN],
    [L2, L2, L1, L3],
];
const writer = (n: number): [string, string] => [WRITERS[n % 4] ?? CAROL, WRITTEN[n % 4] ?? L2];
// The list update of a counted item write (M2-10, L2): the counts after it (the stored list's are 2
// and 1), the item named.
const count = (iid: string, itemCount: number, haveCount: number): m.Doc => ({
    ...{ itemCount, haveCount, countedItem: iid, updatedAt: m.NOW },
});
// The item world with `lid` deleting (M2-11, L4), and the flag that sets it.
const flagged = (lid: string): Record<string, m.Doc> => ({
    ...ITEMED,
    [list(lid)]: { ...ITEMED[list(lid)], deleting: true },
});
const FLAG: m.Doc = { deleting: true, updatedAt: m.NOW };
// Logs (M3-08): the item world with a history in `lid`, `more` on it, and logs of carol, alice and nobody.
const [G1, G2, G3] = ["Gd4RtY7uKp2WsX9zQb6N", "Hf6MjL3cVe8NaT5rBw1S", "Jk9PoU1xZg5CiD7yFm3E"];
const LOG_IDS = [G1, G2, G3, G1.slice(1), `${G1}x`, `${G1.slice(1)}_`];
const log = (lid: string, id = G1): string => `${list(lid)}/history/${id}`;
const logged = (lid: string, more: m.Doc = {}): Record<string, m.Doc> => ({
    ...ITEMED,
    [list(lid)]: { ...ITEMED[list(lid)], historyFrom: m.T0, ...more },
    [log(lid, G1)]: { uid: CAROL, since: m.T0 },
    [log(lid, G2)]: { uid: ALICE, since: m.T0 },
    [log(lid, G3)]: { uid: null, since: m.T0, until: OPENED },
});

// My order (M2-270.2, M2.md K14): a list's stored order document; the writes of its start, sort and moves.
const PLACED = new m.Places({ [I1]: "G" });
const ORDER: m.Doc = { start: I1, startedAt: m.T0, placed: PLACED };
const START: m.Doc = { start: I1, startedAt: m.NOW, placed: new m.Places({}) };
const starts = (lid: string, data: m.Doc = {}): m.Write => set(m.order(lid), { ...START, ...data });
const sorts = (lid: string, sort: string, data: m.Doc = {}): m.Write =>
    up(list(lid), { sort, updatedAt: m.NOW, ...data });
const placed = (lid: string, of: Record<string, string>, data: m.Doc = {}): m.Write =>
    up(m.order(lid), { placed: new m.Places(of), ...data });
const MOVED = { [I1]: "V", [I2]: "G001V" };
const places = (n: number): Record<string, string> =>
    Object.fromEntries(many(n).map((iid) => [iid, "V"]));
// Each variant of "list: order": what it is, the model's verdict for someone who sees the list, the list before it
// (its sort HAND, its order document, deleting) and its writes or its read.
type State = { sort?: true; order?: true; deleting?: true };
type Make = (lid: string) => m.Write[] | m.Request;
type Variant = [string, "allowed" | "denied", State, Make];
const HAND: State = { sort: true, order: true };
const [YES, NO] = ["allowed", "denied"] as const;
const started = (what: string, want: Variant[1], start: string): Variant => [
    ...([`a start of ${what}`, want, {}] as const),
    (lid) => [starts(lid, { start }), sorts(lid, "HAND")],
];
const moved = (what: string, want: Variant[1], of: Record<string, string>): Variant => [
    ...([`a move to ${what}`, want, HAND] as const),
    (lid) => [placed(lid, of)],
];
export const STRANGERS = 7; // the first ones, also by someone who cannot see the list
export const ORDERS: [Variant, ...Variant[]] = [
    ["the start", YES, {}, (lid) => [starts(lid), sorts(lid, "HAND")]],
    ["the document of a list in My order without one", YES, { sort: true }, (lid) => [starts(lid)]],
    ["back to today's order", YES, HAND, (lid) => [sorts(lid, "KIND")]],
    ["a move of two items", YES, HAND, (lid) => [placed(lid, MOVED)]],
    ["the order's delete", YES, { ...HAND, deleting: true }, (lid) => [del(m.order(lid))]],
    ["the order's get", YES, HAND, (lid) => ({ op: "get", path: m.order(lid) })],
    ["a query of the orders", NO, HAND, (lid) => ({ op: "list", path: `${list(lid)}/order` })],
    ["a start without sort", NO, {}, (lid) => [starts(lid)]],
    ["a start with sort KIND", NO, {}, (lid) => [starts(lid), sorts(lid, "KIND")]],
    ["sort without the document", NO, {}, (lid) => [sorts(lid, "HAND")]],
    ["a second start", NO, HAND, (lid) => [starts(lid), sorts(lid, "HAND")]],
    ["a start while deleting", NO, { sort: true, deleting: true }, (lid) => [starts(lid)]],
    ["sort while deleting", NO, { ...HAND, deleting: true }, (lid) => [sorts(lid, "KIND")]],
    ["a move while deleting", NO, { ...HAND, deleting: true }, (lid) => [placed(lid, MOVED)]],
    ["the order's delete alone", NO, HAND, (lid) => [del(m.order(lid))]],
    [
        "the flag and the order's delete",
        NO,
        HAND,
        (lid) => [up(list(lid), FLAG), del(m.order(lid))],
    ],
    ["another sort", NO, HAND, (lid) => [sorts(lid, "NAME")]],
    ["sort with a rename", NO, HAND, (lid) => [sorts(lid, "KIND", { name: "Fish" })]],
    ["a start with a place", NO, { sort: true }, (lid) => [starts(lid, { placed: PLACED })]],
    [
        "the start with a place",
        NO,
        {},
        (lid) => [starts(lid, { placed: PLACED }), sorts(lid, "HAND")],
    ],
    ["a start of another time", NO, { sort: true }, (lid) => [starts(lid, { startedAt: m.T0 })]],
    ["a start with another key", NO, { sort: true }, (lid) => [starts(lid, { color: 1 })]],
    ["a move and a new start", NO, HAND, (lid) => [placed(lid, MOVED, { start: I2 })]],
    ["places that are a text", NO, HAND, (lid) => [up(m.order(lid), { placed: "" })]],
    started("no items", YES, ""),
    started("2,000 items", YES, many(2000).join("")),
    started("2,001 items", NO, many(2001).join("")),
    started("an id of 19 characters", NO, I1.slice(1)),
    started("an id of 21 characters", NO, `${I1}x`),
    started("an id with a _", NO, `${I1.slice(1)}_`),
    moved("no place, the only one taken out", YES, {}),
    moved("50 characters", YES, { [I1]: `${"0".repeat(49)}1` }),
    moved("51 characters", NO, { [I1]: "1".repeat(51) }),
    moved("a 0 at the end", NO, { [I1]: "V", [I2]: "V0" }),
    moved("an empty place", NO, { [I1]: "" }),
    moved("two places in one entry", NO, { [I1]: "V,W" }),
    moved("two ids in one key", NO, { [`${I1},${I2}`]: "V" }),
    moved("ids of 19 and 21 characters", NO, { [I1.slice(1)]: "V", [`${I2}x`]: "V" }),
    moved("an id with a _", NO, { [`${I1.slice(1)}_`]: "V" }),
    moved("the 4,000th place", YES, places(4000)),
    moved("the 4,001st place", NO, places(4001)),
];

// Entries (M3-08.1.1): a change's writes to the item and its entry. "alone" is a removal's entry of an item that is
// not there, without a write, so that only the entry's own rule judges it. The next three are of the list's name (M3-19):
// its rename, and an entry of the name it has, beside the deleting flag and without a write. The last two are of My order
// (M3-25.1): a move of I1 from its place to another, and one that takes it out.
const fields = (of: m.Doc): m.Fields => new m.Fields(of);
const MILK = fields({ name: "Milk", have: false, createdAt: m.T0 });
const now = (uid: string): m.Doc => ({ updatedAt: m.NOW, updatedBy: uid });
type Edit = (uid: string, lid: string) => [m.Write[], m.Doc];
const UNTICKED = fields({ have: false });
const named = (name: string): m.Fields => fields({ name });
const at = (place: string): m.Fields => fields({ place });
const KEPT: m.Doc = { item: null, before: named("Fish"), after: named("Food") };
type Kind =
    "tick" | "rename" | "remove" | "add" | "alone" | "list" | "flag" | "still" | "move" | "back";
const CHANGES: Record<Kind, Edit> = {
    tick: (uid, lid) => [
        [up(item(lid), { have: true, ...now(uid) }), up(list(lid), count(I1, 2, 2))],
        { before: UNTICKED, after: fields({ have: true }), name: "Milk" },
    ],
    rename: (uid, lid) => [
        [up(item(lid), { name: "Oat milk", ...now(uid) })],
        { before: fields({ name: "Milk" }), after: fields({ name: "Oat milk" }) },
    ],
    remove: (_uid, lid) => [
        [del(item(lid)), up(list(lid), count(I1, 1, 1))],
        { before: MILK, after: null },
    ],
    add: (uid, lid) => [
        [
            set(item(lid, I2), { ...MILK.of, createdBy: uid, ...now(uid) }),
            up(list(lid), count(I2, 3, 1)),
        ],
        { item: I2, before: null, after: MILK },
    ],
    alone: () => [[], { item: I9, before: MILK, after: null }],
    list: (_uid, lid) => [
        [up(list(lid), { name: "Fish", updatedAt: m.NOW })],
        { item: null, before: named("Food"), after: named("Fish") },
    ],
    flag: (_uid, lid) => [[up(list(lid), { deleting: true, updatedAt: m.NOW })], KEPT],
    still: () => [[], KEPT],
    move: (_uid, lid) => [
        [placed(lid, MOVED)],
        { before: at("G"), after: at("V"), name: "Milk", move: true },
    ],
    back: (_uid, lid) => [
        [placed(lid, {})],
        { before: at("G"), after: fields({}), name: "Milk", move: true, undoes: I1 },
    ],
};
// Each variant of "entry: write": the model's verdict for a member, the change, what its entry has instead, and the
// log, the entry's id, the keys of the list and the member's joinedAt when not the usual ones.
type Around = { log?: string; cid?: string; list?: m.Doc; joinedAt?: Date; none?: true };
type Written = [Variant[1], keyof typeof CHANGES, m.Doc, Around?];
export const ENTRIES: [Written, ...Written[]] = [
    [YES, "tick", {}],
    [YES, "remove", {}],
    [YES, "add", {}],
    [YES, "alone", {}],
    [YES, "rename", { base: m.T0, undoes: I1, step: "before" }],
    [YES, "rename", { redoes: I2, step: "other" }],
    [YES, "rename", { undoes: I2, step: "late" }],
    [NO, "alone", { undoes: I9 }],
    [NO, "alone", { redoes: I1 }],
    [NO, "alone", { undoes: I1, redoes: I2 }],
    [NO, "alone", { step: "other" }],
    [NO, "alone", { undoes: I1, step: "both" }],
    [NO, "alone", { step: "late" }],
    [NO, "alone", { redoes: I2, step: "late" }],
    [NO, "alone", { at: m.T0 }],
    [NO, "alone", { name: "Milk" }],
    [NO, "alone", { item: `${I9}/x/y` }],
    [NO, "rename", { mine: true }],
    [NO, "rename", { after: fields({ name: "Fish" }) }],
    [NO, "rename", { after: fields({ name: "Oat milk", createdBy: ALICE }) }],
    [NO, "rename", { before: fields({ name: "Milk", have: false }) }],
    [NO, "rename", { before: fields({ name: "a".repeat(201) }) }],
    [NO, "alone", { item: I1, before: UNTICKED, after: UNTICKED, name: "Milk" }],
    [NO, "alone", {}, { cid: `${I3}x` }],
    [NO, "alone", {}, { log: G2 }],
    [NO, "alone", {}, { log: G3 }],
    [NO, "alone", {}, { list: { deleting: true } }],
    [NO, "alone", {}, { list: { historyFrom: OPENED } }],
    [NO, "alone", {}, { joinedAt: OPENED }],
    [NO, "alone", {}, { none: true }],
    [YES, "list", {}],
    [YES, "list", { base: m.T0, before: named(EIGHTY), undoes: I1 }],
    [NO, "list", { after: named("Food") }],
    [NO, "list", { before: named(EIGHTY_ONE) }],
    [NO, "list", { before: named(EIGHTY_ONE), undoes: I1 }],
    [NO, "list", { before: fields({ name: "Food", have: false }) }],
    [NO, "list", { before: null }],
    [NO, "list", { name: "Milk" }],
    [NO, "list", { mine: true }],
    [YES, "list", { undoes: I1, step: "other" }],
    [NO, "list", { step: "other" }],
    [NO, "list", { undoes: I1, step: "both" }],
    [NO, "list", { redoes: I1 }],
    [NO, "list", {}, { log: G2 }],
    [NO, "list", { item: I1 }],
    [NO, "tick", { item: null }],
    [NO, "flag", {}],
    [NO, "still", {}],
    [YES, "move", {}],
    [YES, "move", { before: fields({}), redoes: I2 }],
    [YES, "back", {}],
    [NO, "move", { after: at("W") }],
    [NO, "move", { name: "" }],
    [NO, "move", { move: false }],
    [NO, "move", { base: m.T0 }],
    [NO, "move", { step: "other", undoes: I1 }],
    [NO, "move", { before: at("V0") }],
    [NO, "move", { before: fields({ place: "G", createdBy: ALICE }) }],
    [NO, "back", { item: `${I1}x` }],
];

// The n-th variant of a document: users doc holding null or an id, member doc of either role,
// household live or a tombstone of any owner.
function variant(path: string, n: number): m.Doc {
    if (path.startsWith("users/")) return { householdId: [null, H1, H2, H3][n % 4] ?? null };
    if (path.includes("/members/")) return { ...MEMBER, role: n % 2 ? "owner" : "member" };
    const tomb = n % 3 === 0;
    return { ...LIVE, ownerUid: UIDS[n % 4] ?? BOB, name: tomb ? "" : "Home", deleted: tomb };
}
// The documents a background may hold, and every get and list a read may make.
const DOCS = [
    ...UIDS.map(m.user),
    ...[H1, H2, H3].flatMap((hid) => [m.household(hid), ...UIDS.map((u) => m.member(hid, u))]),
];
const LISTS = [...[H1, H2, H3].map((hid) => `${m.household(hid)}/members`), "users", "households"];
const READS: m.Request[] = [
    ...[...DOCS, "config/app"].map((path) => ({ op: "get" as const, path })),
    ...LISTS.map((path) => ({ op: "list" as const, path })),
];
// Invite reads: both codes, and lists without a filter, of H1, of carol's and of alice's (removed)
// in H1, of H2 (#280), and of carol's in H2, her leftover under dan's tombstone (#281).
const INVITE_READS: m.Request[] = [
    ...[CODE, CODE2].map((code) => ({ op: "get" as const, path: `invites/${code}` })),
    ...Array.of<m.Doc>(
        {},
        { householdId: H1 },
        { householdId: H1, createdBy: CAROL },
        { householdId: H1, createdBy: ALICE },
        { householdId: H2 },
        { householdId: H2, createdBy: CAROL },
    ).map((where) => ({ op: "list" as const, path: "invites", where })),
];

// A change to what the cases are (the templates here, the tweaks, `cases` below) makes numbers in
// fuzz-cases.json old and the mutant tests slow again: run `npm run renew-fuzz-cases` (M2-183).
export const TEMPLATES: Record<string, (n: number) => Draft> = {
    // A read by any user of any document.
    read: (n) => ({ ...draft(UIDS[n % 4] ?? ALICE, SEEN), read: READS[(n >> 2) % READS.length] }),
    "create household": () =>
        draft(
            ALICE,
            { [m.user(ALICE)]: points(null) },
            set(m.household(H2), NEW),
            set(m.member(H2, ALICE), OWNER),
            up(m.user(ALICE), points(H2)),
        ),
    // By n % 3: today's app's (0); createdBy emptied too (1), or set to the new owner (2) (M2-346).
    transfer: (n) =>
        draft(
            BOB,
            CAROLS,
            up(m.household(H1), {
                ownerUid: CAROL,
                ...[{}, { createdBy: null }, { createdBy: CAROL }][n % 3],
            }),
            up(m.member(H1, BOB), { role: "member" }),
            up(m.member(H1, CAROL), { role: "owner" }),
        ),
    "display name": () => draft(CAROL, CAROLS, up(m.member(H1, CAROL), { displayName: "C" })),
    "users doc: set": () =>
        draft(CAROL, { ...CAROLS, [m.user(CAROL)]: points(null) }, up(m.user(CAROL), points(H1))),
    "users doc: clear": () =>
        draft(DAN, { ...HOME, [m.user(DAN)]: points(H1) }, up(m.user(DAN), points(null))),
    "users doc: create": () => draft(BOB, {}, set(m.user(BOB), { householdId: null, name: "B" })),
    // carol's name, with PINS and an archived list stored; or (M2-197) her pins, by n % 16: the name (0); the
    // first pin (1) or one more (2); 500 ids (3) or 501 (4); none left (5); ids of 19 and 21
    // characters (6), one with a `_` (7), an entry of two ids (8), an empty text for a list (9); a
    // pin that also clears her household, of which she is a member (10); by alice (11); a create of
    // her doc with a pin (12). M2-199: she archives a list and its pin goes (13); archives 501 (14), or
    // two ids in one entry (15).
    "users doc: name": (n) => {
        const v = n % 16;
        const pins = Array.of<m.Value>(
            ...[[L3], [...PINS, L3], many(500), many(501), [], [L1.slice(1), `${L2}x`]],
            ...[[`${L1.slice(1)}_`], [`${L1},${L2}`], "", [L3], [L3], [L3]],
        )[v - 1];
        const archived = [[L3, L1], many(501), [`${L1},${L2}`]][v - 13];
        const marks: m.Doc = archived ? { archived, pinned: [L2] } : { name: "C" };
        const data: m.Doc = pins === undefined ? marks : { pinned: pins };
        const hers = v === 1 ? points(H1) : { ...points(H1), pinned: PINS, archived: [L3] };
        const world = { ...SEEN, [m.user(CAROL)]: hers };
        if (v === 10) return draft(CAROL, world, up(m.user(CAROL), { ...data, ...points(null) }));
        if (v === 12) return draft(CAROL, CAROLS, set(m.user(CAROL), { ...points(null), ...data }));
        return draft(v === 11 ? ALICE : CAROL, world, up(m.user(CAROL), data));
    },
    // Each invite reader (n % 5) and each invite read.
    "invite: read": (n) => ({
        ...draft(ALICE, SEEN),
        caller: READERS[n % READERS.length] ?? UNVERIFIED,
        read: INVITE_READS[Math.floor(n / READERS.length) % INVITE_READS.length],
    }),
    // With H1's count, a new window, in the batch (M2-15.1). By n % 16: the base case (0, 12 to 15);
    // an expiry after 7 days, now or past (1 to 3); the household a tombstone that keeps its name, so
    // P2 holds (4); alice's own, not a member (5); without the count, CODE's hash stored in a live
    // window (6); a count of CODE3's hash (7); CODE3 created too, with the one count (8); +1 in a
    // live window of 5 (9); a secret of 21 characters (10) or a code of H2 (11), each counted by its
    // own hash, so only the code check (P3) denies (the id tweaks no longer reach it: the count names
    // CODE).
    "invite: create": (n) => {
        const v = n % 16;
        const expiresAt = ([SOON, LATE, m.NOW, m.T0] as const)[v] ?? SOON;
        const by = v === 5 ? ALICE : CAROL;
        const stored = v === 6 ? HASH : HASH3; // 6: CODE's own, as for a re-created code (P3)
        const open: m.Doc =
            v === 6 || v === 9
                ? { inviteWindow: OPENED, invitesInWindow: 5, countedInvite: stored }
                : {};
        const world = { ...CAROLS, [m.household(H1)]: { ...LIVE, deleted: v === 4, ...open } };
        const asked: m.Doc = { ...ASKED, createdBy: by, expiresAt };
        const code = v === 10 ? CODE.slice(0, -1) : v === 11 ? CODE2 : CODE;
        const codes = v === 8 ? [code, CODE3] : [code];
        const hash = v === 7 ? HASH3 : m.countedInvite(code);
        const counted: m.Doc = { invitesInWindow: 1, countedInvite: hash };
        const count = up(
            m.household(H1),
            v === 9 ? { ...counted, invitesInWindow: 6 } : { ...counted, inviteWindow: m.NOW },
        );
        const creates = codes.map((c) => set(`invites/${c}`, asked));
        return draft(by, world, ...creates, ...(v === 6 ? [] : [count]));
    },
    // By n % 16, carol's invite deleted by: her (0, 8 to 15); the owner (1); dan, a plain member,
    // once it has expired or before (2, 3); alice, not a member, once expired (4); under a
    // tombstone, dan once expired (only LIVE on the expired cleanup denies it), the owner, and
    // carol, her own (#281) (5 to 7).
    "invite: delete": (n) => {
        const v = n % 16;
        const invite = { ...INVITE, expiresAt: [2, 4, 5].includes(v) ? m.T0 : LATER };
        const home = { ...LIVE, deleted: v === 5 || v === 6 || v === 7 };
        const dans = { ...MEMBER, viaInvite: CODE }; // he joined through it; it was made again (P3)
        const world = { ...CAROLS, [m.member(H1, DAN)]: dans, [m.household(H1)]: home };
        const uid = [CAROL, BOB, DAN, DAN, ALICE, DAN, BOB, CAROL][v] ?? CAROL;
        return draft(uid, { ...world, [`invites/${CODE}`]: invite }, del(`invites/${CODE}`));
    },
    "users doc: delete": () => draft(ALICE, { [m.user(ALICE)]: points(null) }, del(m.user(ALICE))),
    // dan joins bob's household through carol's invite (M1-54): his member doc, the invite's delete
    // and his users doc in one batch. By n % 16: the base case (0, 11, 13 to 15); the invite
    // expired (1); its creator, carol, no longer a member (2 and 12: with M1-11's templates in the
    // ninth weight, seed 1 found the former-member mutant only at case 8298 of the 9000 cap with
    // slot 2 alone); the invite kept (3); dan's doc with role owner, an earlier joinedAt or an
    // unknown key (4 to 6); an invite to H2, which dan owns, so he may delete it (7); the household
    // a tombstone that keeps its name (8); dan already a member, his doc set again unchanged, so
    // only the delete's !M(uid) denies (9); another of carol's invites deleted too, which his doc
    // does not name (10).
    join: (n) => {
        const v = n % 16;
        const code = v === 7 ? CODE2 : CODE;
        const joinedAt = v === 9 ? m.T0 : m.NOW; // 9: a stored time, as his doc already has it
        const doc: m.Doc = { ...MEMBER, joinedAt, viaInvite: code, ...JOINED[v] };
        const expiresAt = v === 1 ? m.T0 : LATER;
        const world: Record<string, m.Doc> = {
            ...(v === 2 || v === 12 ? HOME : CAROLS),
            [m.household(H1)]: { ...LIVE, deleted: v === 8 },
            [`invites/${code}`]: { ...INVITE, householdId: v === 7 ? H2 : H1, expiresAt },
        };
        if (v === 7) world[m.household(H2)] = { ...LIVE, ownerUid: DAN };
        if (v === 9) world[m.member(H1, DAN)] = doc;
        if (v === 10) world[`invites/${CODE3}`] = INVITE;
        const deleted: string[] = v === 3 ? [] : v === 10 ? [code, CODE3] : [code];
        const writes = [set(m.member(H1, DAN), doc), ...deleted.map((c) => del(`invites/${c}`))];
        return draft(
            DAN,
            { ...world, [m.user(DAN)]: points(null) },
            ...writes,
            up(m.user(DAN), points(H1)),
        );
    },
    // M2-15, the invite cap: carol's +1 in bob's H1, the window open with 5 (base: 0, 10 to 15). By
    // n % 16: a new window without the keys (1) or after a window of one ended (2); +1 to 21 (3), to
    // 20 (7); a new window inside the live one (4); dan, no member, +1 (5); with the invite create,
    // the app's batch (6); +1 that moves the window forward to now (8) or back (9).
    "invite cap": (n) => {
        const v = n % 16;
        const count = v === 3 ? 20 : v === 7 ? 19 : v === 2 ? 1 : 5;
        const start = v === 2 ? m.T0 : OPENED;
        const window: m.Doc =
            v === 1 ? {} : { inviteWindow: start, invitesInWindow: count, countedInvite: HASH };
        const world = { ...CAROLS, [m.household(H1)]: { ...LIVE, ...window } };
        const moved: m.Doc = v === 8 || v === 9 ? { inviteWindow: v === 8 ? m.NOW : m.T0 } : {};
        const counted = { invitesInWindow: count + 1, countedInvite: HASH3, ...moved };
        const opened = { ...counted, inviteWindow: m.NOW, invitesInWindow: 1 };
        const invite = v === 6 ? [set(`invites/${CODE3}`, ASKED)] : [];
        const update = up(m.household(H1), [1, 2, 4].includes(v) ? opened : counted);
        return draft(v === 5 ? DAN : CAROL, world, ...invite, update);
    },
    // M1-95, once the soft delete's extension point: bob's soft delete of H1, createdBy nulled
    // (M2-16; the base case); by n % 8 under dan's tombstone H2: dan's cleanup of carol's member
    // doc, alice's marker or the invite (1 to 3), his get and list of the markers (4, 5); carol's
    // own member doc deleted with her users-doc clear (P6), there (6) or already gone (7). The soft
    // delete (0) by (n >> 3) % 4: the base case (0, 3); createdBy kept, not written (1); on a
    // household whose createdBy is already null, not written (2).
    tombstone: (n) => {
        const v = n % 8;
        const marker = `${m.household(H2)}/removed/${ALICE}`;
        const carols = v === 7 ? {} : { [m.member(H2, CAROL)]: MEMBER };
        const world = {
            ...SEEN,
            ...carols,
            [marker]: { removedAt: m.T0 },
            [m.user(CAROL)]: points(H2),
        };
        const reads: m.Request[] = [
            { op: "get", path: marker },
            { op: "list", path: `${m.household(H2)}/removed` },
        ];
        const gone = [m.member(H2, CAROL), marker, `invites/${CODE2}`][v - 1];
        const s = (n >> 3) % 4;
        const soft: m.Doc = {
            deleted: true,
            name: "",
            ...(s === 1 || s === 2 ? {} : { createdBy: null }),
        };
        const home = { ...HOME, [m.household(H1)]: { ...LIVE, createdBy: s === 2 ? null : BOB } };
        if (v === 0) return draft(BOB, home, up(m.household(H1), soft));
        if (v === 4 || v === 5) return { ...draft(DAN, world), read: reads[v - 4] };
        if (gone !== undefined) return draft(DAN, world, del(gone));
        return draft(CAROL, world, del(m.member(H2, CAROL)), up(m.user(CAROL), points(null)));
    },
    // M1-11, Leave: carol, a plain member of bob's H1, deletes her member doc and her invite and
    // clears her users doc (the base case). By n % 8: bob, the owner, leaves (1); carol's member
    // doc already gone (2); she deletes dan's alone (3); she writes her own marker in it (4).
    leave: (n) => {
        const v = n % 8;
        const by = v === 1 ? BOB : CAROL;
        const carols = v === 2 ? {} : { [m.member(H1, CAROL)]: MEMBER };
        const dans = { [m.member(H1, DAN)]: MEMBER, [`invites/${CODE}`]: INVITE };
        const world = { ...HOME, ...carols, ...dans, [m.user(by)]: points(H1) };
        if (v === 3) return draft(CAROL, world, del(m.member(H1, DAN)));
        const mark = v === 4 ? [set(m.marker(H1, CAROL), { removedAt: m.NOW })] : [];
        const invites = by === CAROL ? [del(`invites/${CODE}`)] : [];
        const writes = [del(m.member(H1, by)), ...invites, ...mark];
        return draft(by, world, ...writes, up(m.user(by), points(null)));
    },
    // M1-11, Remove member: bob deletes carol's member doc and her invite and writes her marker
    // (the base case). By n % 8: an overwrite of her leftover marker (1); the member delete with
    // the leftover marker and no marker write (2), or with neither (3); bob removes himself (4);
    // the marker alone, carol staying a member (5); carol's member doc already gone (6); the
    // marker with another field (7).
    "remove member": (n) => {
        const v = n % 8;
        const target = v === 4 ? BOB : CAROL;
        const leftover = v === 1 || v === 2 ? { [m.marker(H1, CAROL)]: { removedAt: m.T0 } } : {};
        const carols = v === 6 ? {} : { [m.member(H1, CAROL)]: MEMBER };
        const world = { ...HOME, ...carols, ...leftover, [`invites/${CODE}`]: INVITE };
        const member = v === 5 ? [] : [del(m.member(H1, target))];
        const marker: m.Doc = { removedAt: m.NOW, ...(v === 7 ? { by: BOB } : {}) };
        const mark = v === 2 || v === 3 ? [] : [set(m.marker(H1, target), marker)];
        return draft(BOB, world, ...member, ...mark, del(`invites/${CODE}`));
    },
    // M1-11: in his live household bob gets, lists or deletes (n % 3) alice's marker (the base
    // case); carol, a plain member, tries the same (n % 6 > 2).
    markers: (n) => {
        const marker = m.marker(H1, ALICE);
        const d = draft(n % 6 > 2 ? CAROL : BOB, { ...CAROLS, [marker]: { removedAt: m.T0 } });
        const list = `${m.household(H1)}/removed`;
        const reads: m.Request[] = [
            { op: "get", path: marker },
            { op: "list", path: list },
        ];
        const read = reads[n % 3];
        return read ? { ...d, read } : { ...d, writes: [del(marker)] };
    },
    // M2-07, M2-08: each user (n % 4) reads a list or queries them ((n >> 2) % 9): alice the
    // creator of L1, removed from H1; bob H1's owner; carol its member; dan H2's tombstone member.
    "list: read": (n) => ({
        ...draft(UIDS[n % 4] ?? ALICE, LISTED),
        read: LIST_READS[(n >> 2) % LIST_READS.length],
    }),
    // M2-07, Create list: alice's new private plain list (the base case). By n % 8: a collection
    // (1); a name of 80 code points, non-BMP (2), or of 81 (3); a kind outside the two (4); a count
    // above 0 (5, 6); sharedWith a household (7), bob's, which she is no member of.
    "list: create": (n) => {
        const changed = Array.of<m.Doc>(
            {},
            { kind: "COLLECTION" },
            { name: EIGHTY },
            { name: EIGHTY_ONE },
            { kind: "PACKING" },
            { itemCount: 1 },
            { haveCount: 1 },
            { sharedWith: H1 },
        )[n % 8];
        return draft(ALICE, CAROLS, set(list(L1), { ...NEW_LIST, ...changed }));
    },
    // M2-07, M2-08, Update list: alice renames her list (the base case). By n % 17: bob renames it
    // (1); a name of 80 code points, non-BMP (2), or of 81 (3); no updatedAt (4); a rename of L2 by
    // carol, a member (5), by alice, removed (6), of L3 by dan under the tombstone (7); shape 2:
    // bob's stop-share of L2 (8) and of L3 (9), carol's (10), alice's share of L1 with H1, which she
    // was removed from (11), bob's of L3 from H2 to his H1 (12), his stop-share of L2 plus a rename
    // (13); L1 as carol's, her share with H1 (14), as dan's, his share with his tombstone H2 (15);
    // carol's share of alice's private L1 with her H1 (16); M2-14, the owner's unshare: of L1 as
    // alice's (removed) shared with H1, by bob (17), by carol, a plain member (20); of L1 as carol's,
    // a member, by bob (18); of L1 as alice's shared with H2, by dan under his tombstone (19).
    "list: rename": (n) => {
        const v = n % 21;
        const name = [undefined, undefined, EIGHTY, EIGHTY_ONE][v] ?? "Groceries";
        const rename: m.Doc = v === 4 ? { name } : { name, updatedAt: m.NOW };
        const share = (sharedWith: string | null): m.Doc => ({ sharedWith, updatedAt: m.NOW });
        const cases: [string, string, m.Doc][] = [
            [CAROL, L2, rename],
            [ALICE, L2, rename],
            [DAN, L3, rename],
            [BOB, L2, share(null)],
            [BOB, L3, share(null)],
            [CAROL, L2, share(null)],
            [ALICE, L1, share(H1)],
            [BOB, L3, share(H1)],
            [BOB, L2, { ...share(null), name: "Fish" }],
            [CAROL, L1, share(H1)],
            [DAN, L1, share(H2)],
            [CAROL, L1, share(H1)],
            [BOB, L1, share(null)],
            [BOB, L1, share(null)],
            [DAN, L1, share(null)],
            [CAROL, L1, share(null)],
        ];
        const [uid, lid, data] = cases[v - 5] ?? [v === 1 ? BOB : ALICE, L1, rename];
        const creator = [ALICE, CAROL, ALICE, ALICE][v - 17];
        const sharedWith = v === 19 ? H2 : H1;
        const mine = v === 14 || v === 15 ? { ...STORED_LIST, createdBy: uid } : undefined;
        const theirs =
            creator === undefined ? mine : { ...STORED_LIST, createdBy: creator, sharedWith };
        const own = theirs === undefined ? {} : { [list(L1)]: theirs };
        return draft(uid, { ...LISTED, ...own }, up(list(lid), data));
    },
    // M2-09: each user (n % 4) gets an item of a list or queries its items ((n >> 2) % 6).
    "item: read": (n) => ({
        ...draft(UIDS[n % 4] ?? ALICE, ITEMED),
        read: ITEM_READS[(n >> 2) % ITEM_READS.length],
    }),
    // M2-09, M2-10, Create item, counted: by writer(n); by (n >> 2) % 12: the app's item (0); both
    // years (1); a year of 1899 (2) or after the request's year + 50 (3); a name of 201 code points
    // (4); a createdAt before the request (5) or after it (6); the 2,000th item (7), the 2,001st (8);
    // without the list's count (9); a second item, i3, with the one count (10); an id of 21
    // characters, counted, so only the id denies (11, #996). The tweaks change the other fields.
    "item: create": (n) => {
        const [uid, lid] = writer(n);
        const v = (n >> 2) % 12;
        const iid = v === 11 ? `${I2}x` : I2;
        const changed = Array.of<m.Doc>(
            {},
            { releaseYear: 1900, reReleaseYear: MAX_YEAR },
            { releaseYear: 1899 },
            { reReleaseYear: MAX_YEAR + 1 },
            { name: "a".repeat(201) },
            { createdAt: m.T0 },
            { createdAt: LATE },
        )[v];
        const doc: m.Doc = { ...STORED_ITEM, name: "Bread", createdBy: uid, createdAt: m.NOW };
        const data: m.Doc = { ...doc, updatedAt: m.NOW, updatedBy: uid, ...changed };
        const items = [1999, 2000][v - 7] ?? 2;
        const world = { ...ITEMED, [list(lid)]: { ...ITEMED[list(lid)], itemCount: items } };
        const counted = v === 9 ? [] : [up(list(lid), count(iid, items + 1, 1))];
        const second = v === 10 ? [set(item(lid, I3), data)] : [];
        return draft(uid, world, set(item(lid, iid), data), ...counted, ...second);
    },
    // M2-09, M2-10, Update item: by writer(n); by (n >> 2) % 11: a counted tick (0); a rename (1);
    // a year set (2), of 1899 (3); createdBy (4) or createdAt (5) changed; a counted tick with a
    // rename (6); a second counted tick, of an item stored as had (7, #207); a tick without the
    // list's count (8); a rename with a create's count (9) or a delete's (10) naming the item.
    "item: update": (n) => {
        const [uid, lid] = writer(n);
        const v = (n >> 2) % 11;
        const changed = Array.of<m.Doc>(
            { have: true },
            { name: "Oat milk" },
            { releaseYear: 1999 },
            { releaseYear: 1899 },
            { createdBy: BOB },
            { createdAt: m.NOW },
            { have: true, name: "Oat milk" },
            { have: true },
            { have: true },
            { name: "Oat milk" },
            { name: "Oat milk" },
        )[v];
        const data: m.Doc = { updatedAt: m.NOW, updatedBy: uid, ...changed };
        const had = v === 7 ? { [item(lid)]: { ...STORED_ITEM, have: true } } : {};
        const tick = "have" in data && v !== 8 ? count(I1, 2, 2) : null;
        const counts = [count(I1, 3, 1), count(I1, 1, 1)][v - 9] ?? tick;
        const counted = counts ? [up(list(lid), counts)] : [];
        return draft(uid, { ...ITEMED, ...had }, up(item(lid), data), ...counted);
    },
    // M2-09, M2-10, Delete item, counted: by writer(n); by (n >> 2) % 3, the app's delete (0), a
    // delete's count alone, naming a missing item (1, R3-01), or a count of no change naming the
    // stored item, in a list that names another (2, R4-01).
    "item: delete": (n) => {
        const [uid, lid] = writer(n);
        const v = (n >> 2) % 3;
        const deleted = v === 0 ? [del(item(lid))] : [];
        const other = v === 2 ? { [list(lid)]: { ...ITEMED[list(lid)], countedItem: I9 } } : {};
        const counted = [count(I1, 1, 1), count(I9, 1, 1), count(I1, 2, 1)][v];
        return draft(uid, { ...ITEMED, ...other }, ...deleted, up(list(lid), counted ?? {}));
    },
    // M2-12, Undo create (L5): the counted create of i2 again, its createdAt stored, by writer(n);
    // its adder by (n >> 2) % 7: null (0); bob, L2's creator and a member of H1 too (1); dan, a
    // member of H1 here (2); alice, removed from H1 (3); dan, no member (4); the caller (5); alice
    // as the list's creator, removed from H1 before she unshared it, so only the creator operand of
    // addedBy admits her (6, R1-01).
    "item: undo": (n) => {
        const [uid, lid] = writer(n);
        const v = (n >> 2) % 7;
        const by = [null, BOB, DAN, ALICE, DAN, uid, ALICE][v] ?? null;
        const dans = v === 2 ? { [m.member(H1, DAN)]: MEMBER } : {};
        const hers = v === 6 ? { [list(lid)]: { ...ITEMED[list(lid)], createdBy: ALICE } } : {};
        const data: m.Doc = { ...STORED_ITEM, createdBy: by, updatedAt: m.NOW, updatedBy: uid };
        const counted = up(list(lid), count(I2, 3, 1));
        const world = { ...ITEMED, ...dans, ...hers };
        return draft(uid, world, set(item(lid, I2), data), counted);
    },
    // M2-12, the own-uid anonymise (L6, AUTH-04): by writer(n), of i1 its caller added and changed
    // last; by (n >> 2) % 13: both nulled (0), createdBy (1) or updatedBy (2) alone; an item bob
    // added (3); updatedAt (4) or have (5) changed too; null set back to the caller's uid (6);
    // nothing left to null (7); the list deleting (8); the caller's uid set to bob's (9). M2-13,
    // former members (Q1 A): both nulled, alice's (removed from H1) and dan's (no member) (10); dan's
    // while he is a member of H1 (11); alice's as the list's creator, removed from H1 before she
    // unshared it, so only formerUid's creator test denies it (12).
    "item: anonymise": (n) => {
        const [uid, lid] = writer(n);
        const v = (n >> 2) % 13;
        const kept: m.Doc = v === 7 ? { createdBy: null, updatedBy: null } : {};
        const by = new Map<number, m.Value>([
            [3, BOB],
            [6, null],
            [10, ALICE],
            [11, DAN],
            [12, ALICE],
        ]);
        const stored: m.Doc = {
            ...STORED_ITEM,
            ...{
                createdBy: by.has(v) ? (by.get(v) ?? null) : uid,
                updatedBy: v === 10 ? DAN : uid,
            },
            ...kept,
        };
        const changed = Array.of<m.Doc>(
            { createdBy: null, updatedBy: null },
            { createdBy: null },
            { updatedBy: null },
            { createdBy: null, updatedBy: null },
            { createdBy: null, updatedBy: null, updatedAt: m.NOW },
            { createdBy: null, updatedBy: null, have: true },
            { createdBy: uid },
            { createdBy: null, updatedBy: null },
            { createdBy: null, updatedBy: null },
            { createdBy: BOB },
        )[v] ?? { createdBy: null, updatedBy: null };
        const dans = v === 11 ? { [m.member(H1, DAN)]: MEMBER } : {};
        const hers = v === 12 ? { [list(lid)]: { ...ITEMED[list(lid)], createdBy: ALICE } } : {};
        const world = { ...(v === 8 ? flagged(lid) : ITEMED), ...dans, ...hers };
        return draft(uid, { ...world, [item(lid)]: stored }, up(item(lid), changed));
    },
    // M2-11, the flag (Update list shape 4): by writer(n); by (n >> 2) % 5: the flag (0); deleting
    // false (1); the flag with a rename (2) or without updatedAt (3); a counted tick on a list
    // already flagged (4).
    "list: flag": (n) => {
        const [uid, lid] = writer(n);
        const v = (n >> 2) % 5;
        const tick = up(item(lid), { have: true, updatedAt: m.NOW, updatedBy: uid });
        if (v === 4) return draft(uid, flagged(lid), tick, up(list(lid), count(I1, 2, 2)));
        const data = [{ ...FLAG, deleting: false }, { ...FLAG, name: "Gone" }, { deleting: true }];
        return draft(uid, ITEMED, up(list(lid), data[v - 1] ?? FLAG));
    },
    // M2-11, Delete list, items: by writer(n), in the list deleting; by (n >> 2) % 6: the list (0);
    // a page of its items without a count, i1 and the missing i9 (1); the list not deleting (2); the
    // items and the list in one batch (3); an item rename (4) or a counted delete (5).
    "list: delete": (n) => {
        const [uid, lid] = writer(n);
        const v = (n >> 2) % 6;
        const page = [del(item(lid)), del(item(lid, I9))];
        const writes = [
            [del(list(lid))],
            page,
            [del(list(lid))],
            [del(item(lid)), del(list(lid))],
            [up(item(lid), { name: "Oat milk", updatedAt: m.NOW, updatedBy: uid })],
            [del(item(lid)), up(list(lid), count(I1, 1, 1))],
        ][v];
        return draft(uid, v === 2 ? ITEMED : flagged(lid), ...(writes ?? []));
    },
    // M2-270.2, My order: ORDERS by n >> 2; the first STRANGERS of them by writer(n), the rest by carol in L2 or
    // alice in her private L1 (n % 4 of 0 or 1, 2 or 3).
    "list: order": (n) => {
        const v = (n >> 2) % ORDERS.length;
        const [uid, lid] = writer(v < STRANGERS ? n : n & 2);
        const [, , state, make] = ORDERS[v] ?? ORDERS[0];
        const world: Record<string, m.Doc> = { ...(state.deleting ? flagged(lid) : ITEMED) };
        if (state.sort) world[list(lid)] = { ...world[list(lid)], sort: "HAND" };
        if (state.order) world[m.order(lid)] = ORDER;
        const made = make(lid);
        return made instanceof Array
            ? draft(uid, world, ...made)
            : { ...draft(uid, world), read: made };
    },
    // M3-08, the start of a list's history (Update list shape 6): by writer(n); by (n >> 2) % 6: the start
    // (0); a second one (1); at another time (2); with a rename (3); without updatedAt (4); deleting (5).
    "list: history": (n) => {
        const [uid, lid] = writer(n);
        const v = (n >> 2) % 6;
        const start: m.Doc = { historyFrom: m.NOW, updatedAt: m.NOW };
        const wrong: m.Doc[] = [{ historyFrom: OPENED }, { name: "Fish" }, { updatedAt: m.T0 }];
        const world = v === 1 ? logged(lid) : v === 5 ? flagged(lid) : ITEMED;
        return draft(uid, world, up(list(lid), { ...start, ...wrong[v - 2] }));
    },
    // M3-09, the share of a list with a history: L1 is the caller's and private, by n % 4 carol's (0) and alice's
    // (1), as a member of H1 and not; carol's share of bob's (2); dan's with his tombstone (3); by (n >> 2) % 8: the
    // share (0); as an older version's, with neither key (1); historyFrom at another time (2); without historyPrivate
    // (3), or false (4); with a rename (5); from H2 to H1 (6); the list without a history (7).
    "list: share": (n) => {
        const v = (n >> 2) % 8;
        const uid = [CAROL, ALICE, CAROL, DAN][n % 4] ?? CAROL;
        const stored: m.Doc = {
            ...{ createdBy: n % 4 === 2 ? BOB : uid, sharedWith: v === 6 ? H2 : null },
            ...(v === 7 ? {} : { historyFrom: m.T0 }),
        };
        const share: m.Doc = { sharedWith: uid === DAN ? H2 : H1, updatedAt: m.NOW };
        const changed: m.Doc = {
            ...share,
            ...(v === 1 ? {} : { historyFrom: v === 2 ? OPENED : m.NOW }),
            ...(v === 1 || v === 3 ? {} : { historyPrivate: v !== 4 }),
            ...(v === 5 ? { name: "Fish" } : {}),
        };
        const world = { ...ITEMED, [list(L1)]: { ...ITEMED[list(L1)], ...stored } };
        return draft(uid, world, up(list(L1), changed));
    },
    // M3-09, close a log: by writer(n); by (n >> 2) % 11: one's own (0); that of dan, no member of H1 (1; in L3, by
    // dan, alice's), of dan as one (2), of alice as the list's creator, removed from H1 (3, her own by her); one's own again with
    // another until (4), another since (5), another key (6), bob's uid (7), or no uid (8); the closed one once more
    // (9), or with one's own uid (10).
    "log: close": (n) => {
        const [uid, lid] = writer(n);
        const v = (n >> 2) % 11;
        const of = v === 3 || uid === DAN ? ALICE : DAN;
        const world: Record<string, m.Doc> = {
            ...logged(lid, v === 3 ? { createdBy: ALICE } : {}),
            ...(v === 2 ? { [m.member(H1, DAN)]: MEMBER } : {}),
            [log(lid, G1)]: { uid: v > 0 && v < 4 ? of : uid, since: m.T0 },
        };
        const wrong: m.Doc[] = [{ until: m.T0 }, { since: OPENED }, { name: "C" }, { uid: BOB }];
        const closed: m.Doc = { uid: v === 10 ? uid : null, until: m.NOW, ...wrong[v - 4] };
        const id = log(lid, v > 8 ? G3 : G1);
        return draft(uid, world, v === 8 ? up(id, { until: m.NOW }) : up(id, closed));
    },
    // M3-09.1, delete a list with a history, deleting: by writer(n), or (5, 7 to 9, 11) carol or alice in her L1, its logs and entries from T0 (older than what
    // carol reads) and OPENED; by (n >> 2) % 13: the later entry (0), the older one (1); her log, the later one (2), an older one
    // (3); (0) while the list is not deleting (4); historyCleared (6), with a rename (5), with historyPrivate stored (7), on a list that is not
    // deleting (8), or of false (9); the list's delete after it (10) and without it (11); an
    // entry that is gone (12).
    "history: delete": (n) => {
        const v = (n >> 2) % 13;
        const [uid, lid] = writer([5, 7, 8, 9, 11].includes(v) ? n & 2 : n);
        const world: Record<string, m.Doc> = {
            ...logged(lid, {
                historyFrom: new Date(OPENED.getTime() - 1000),
                ...(v === 4 || v === 8 ? {} : { deleting: true }),
                ...(v === 7 ? { historyPrivate: true } : {}),
                ...(v === 10 ? { historyCleared: true } : {}),
            }),
            [log(lid, G1)]: { uid, since: OPENED },
        };
        const entry = (cid: string): string => `${log(lid, G3)}/changes/${cid}`;
        world[entry(I1)] = { item: I1, at: m.T0 };
        world[entry(I2)] = { item: I1, at: OPENED };
        const gone = [entry(I2), entry(I1), log(lid, G1), log(lid, G3), entry(I2)][v];
        if (v === 12) return draft(uid, world, del(entry(I3)));
        if (gone ?? v > 9) return draft(uid, world, del(gone ?? list(lid)));
        const more: m.Doc = v === 5 ? { name: "Fish" } : {};
        const cleared: m.Doc = { historyCleared: v !== 9, updatedAt: m.NOW, ...more };
        return draft(uid, world, up(list(lid), cleared));
    },
    // M3-08, make a log: by writer(n); by (n >> 2) % 9: one's own (0); an id of 21 characters (1); bob's
    // uid (2); a uid of null (3); another since (4); with an until (5); the list without a history (6) or
    // deleting (7); over a stored log of carol's (8).
    "log: make": (n) => {
        const [uid, lid] = writer(n);
        const v = (n >> 2) % 9;
        const wrong: m.Doc[] = [{ uid: BOB }, { uid: null }, { since: m.T0 }, { until: m.NOW }];
        const id = v === 1 ? `${I2}x` : v === 8 ? G1 : I2;
        const world = v === 6 ? ITEMED : logged(lid, v === 7 ? { deleting: true } : {});
        return draft(uid, world, set(log(lid, id), { uid, since: m.NOW, ...wrong[v - 2] }));
    },
    // M3-08, find logs: each user (n % 4), of each list; by (n >> 4) % 8: from the list's createdAt on (0), 1 ms
    // earlier (1), without a start (2), carol's by uid (3), alice's from there on (4), a get of carol's (5), of the
    // closed one (6) or of none (7). By (n >> 7) % 4 the list was made again since (3).
    "log: read": (n) => {
        const lid = [L2, L2, L1, L3][(n >> 2) % 4] ?? L2;
        const again: m.Doc = (n >> 7) % 4 === 3 ? { createdAt: OPENED } : {};
        const path = `${list(lid)}/history`;
        const read = [
            { op: "list" as const, path, from: m.T0 },
            { op: "list" as const, path, from: new Date(-1) },
            { op: "list" as const, path },
            { op: "list" as const, path, where: { uid: CAROL } },
            { op: "list" as const, path, where: { uid: ALICE }, from: m.T0 },
            ...[G1, G3, I9].map((id) => ({ op: "get" as const, path: log(lid, id) })),
        ][(n >> 4) % 8];
        return { ...draft([CAROL, ALICE, BOB, DAN][n % 4] ?? CAROL, logged(lid, again)), read };
    },
    // M3-08.1, read entries: each user (n % 4), of each list; by (n >> 4) % 8: carol's log from historyFrom on (0),
    // from createdAt on (1), without a start (2); alice's from historyFrom on (3), without a start (4); the closed
    // one's from there on (5); a get of its entry from before historyFrom (6) or after it (7). By (n >> 7) % 4 the
    // list was made again since (3), after the first entry and before the second.
    "entry: read": (n) => {
        const lid = [L2, L2, L1, L3][(n >> 2) % 4] ?? L2;
        const from = new Date(OPENED.getTime() - 1000);
        const again: m.Doc = (n >> 7) % 4 === 3 ? { createdAt: from } : {};
        const entries = (id: string): string => `${log(lid, id)}/changes`;
        const read = [
            { op: "list" as const, path: entries(G1), from },
            { op: "list" as const, path: entries(G1), from: m.T0 },
            { op: "list" as const, path: entries(G1) },
            { op: "list" as const, path: entries(G2), from },
            { op: "list" as const, path: entries(G2) },
            { op: "list" as const, path: entries(G3), from },
            ...[I1, I2].map((cid) => ({ op: "get" as const, path: `${entries(G3)}/${cid}` })),
        ][(n >> 4) % 8];
        const world: Record<string, m.Doc> = logged(lid, { historyFrom: from, ...again });
        for (const id of [G1, G2, G3]) {
            world[`${entries(id)}/${I1}`] = { item: I1, at: m.T0 };
            world[`${entries(id)}/${I2}`] = { item: I1, at: OPENED };
        }
        const uid = [CAROL, ALICE, BOB, DAN][n % 4] ?? CAROL;
        return { ...draft(uid, world), read };
    },
    // M3-08.1.1, write an entry with its change: ENTRIES by n >> 2, by writer(n), into their own log, G1, whose
    // entries are I1, a change, and I2, its Undo (M3-08.1.1.1); G2 is bob's here. Past the first round of ENTRIES, a
    // variant that is denied for itself is written only by carol in L2 or alice in L1, who may write, so that nothing
    // else denies it: half of its cases judged only the writer, too few for its mutant to be found (M3-19).
    "entry: write": (n) => {
        const v = n >> 2;
        const [want, change, more, around = {}] = ENTRIES[v % ENTRIES.length] ?? ENTRIES[0];
        const [uid, lid] = writer(want === NO && v >= ENTRIES.length ? n - (n % 2) : n);
        const [writes, entry] = CHANGES[change](uid, lid);
        const world = around.none ? { ...ITEMED } : logged(lid, around.list);
        if (change === "move" || change === "back") world[m.order(lid)] = ORDER;
        world[log(lid, G1)] = { uid, since: m.T0 };
        world[log(lid, G2)] = { uid: BOB, since: m.T0 };
        world[`${log(lid, G1)}/changes/${I1}`] = { item: I1, at: m.T0 };
        world[`${log(lid, G1)}/changes/${I2}`] = { item: I1, at: m.T0, undoes: I1 };
        if (around.joinedAt) world[m.member(H1, uid)] = { ...MEMBER, joinedAt: around.joinedAt };
        const data: m.Doc = { item: I1, at: m.NOW, base: null, ...entry, ...more };
        const path = `${log(lid, around.log)}/changes/${around.cid ?? I3}`;
        return draft(uid, world, ...writes, set(path, data));
    },
};
export const EXTENSIONS = Object.keys(TEMPLATES).filter((t) => t.startsWith("M1-"));

// A written value: names around the P4 bounds (blank ones of each kind, non-BMP ones), ids, times,
// the other role, and values of the wrong type.
const CHARS = ["a", " ", "\t", "\n", "\u0001", "\u{a0}", "\u{3000}", "\u{1F3E0}"];
const NAME = fc.oneof(
    fc.constantFrom("Ann", "a".repeat(50), "a".repeat(51), "\u{1F3E0}".repeat(50), "", "  "),
    fc.string({ unit: fc.constantFrom(...CHARS), maxLength: 3 }),
    fc.string({ unit: fc.constantFrom(...CHARS.slice(1, 5)), minLength: 1, maxLength: 3 }),
    fc.string({ unit: fc.constantFrom(...CHARS), minLength: 49, maxLength: 51 }),
);
const TIMES: m.Value[] = [m.T0, m.NOW, SOON, LATE];
const VALUES: m.Value[] = [...UIDS, ...HIDS, "owner", "member", ...TIMES, true, false, null, 42];
// A stored value keeps its PLAN section 3 type: another id, the other role, a tombstone, null.
const STORED: Record<string, m.Value[]> = {
    householdId: [null, H1, H2, H3],
    ownerUid: UIDS,
    createdBy: [null, ALICE],
    deleted: [true, false],
    role: ["owner", "member"],
    displayName: ["Name", " "],
    name: ["Home", ""],
    expiresAt: [m.T0, LATER],
    inviteWindow: [m.T0, OPENED],
    invitesInWindow: [1, 19, 20],
    countedInvite: [HASH, HASH.toLowerCase()],
    kind: ["PLAIN", "COLLECTION"],
    have: [true, false],
    deleting: [true, false],
    sort: ["HAND", "KIND"],
    placed: [new m.Places({}), PLACED],
    pinned: [[], [L1]],
    archived: [[], [L2]],
};
// An `extra` key: one of PLAN section 3 for the collection that the write lacks (P4), or unknown.
const KEYS: Record<string, string[]> = {
    users: ["householdId", "name", "pinned", "archived"],
    households: [...Object.keys(LIVE), "inviteWindow", "invitesInWindow", "countedInvite"],
    members: [...Object.keys(MEMBER), "viaInvite"],
    invites: Object.keys(ASKED),
    lists: [
        ...m.LIST_KEYS,
        "countedItem",
        "deleting",
        "sort",
        "updatedBy",
        "historyFrom",
        "historyPrivate",
        "historyCleared",
    ],
    items: [...m.ITEM_KEYS, ...m.YEARS],
    order: Object.keys(ORDER),
    history: ["uid", "since", "until"],
    changes: [
        "item",
        "before",
        "after",
        "at",
        "base",
        "name",
        "undoes",
        "redoes",
        "step",
        "mine",
        "move",
    ],
};

const KINDS = "value value value field field field rename rename clone clone drop extra op id omit";
const tweak = fc.record({
    kind: fc.constantFrom(...`${KINDS} name name alone tomb gone add auth caller`.split(" ")),
    at: fc.nat(),
    key: fc.nat(),
    value: fc.oneof(NAME, fc.constantFrom(...VALUES)),
    name: NAME,
    v: fc.nat(),
});
type Tweak = typeof tweak extends fc.Arbitrary<infer T> ? T : never;

const pick = <T>(items: readonly T[], i: number): T | undefined => items[i % items.length];
// Another id of the same kind (a uid, a household, list, item or log id, or a code); the ids of a path;
// one id swapped, in an invite's path also as its code's prefix, so a renamed household keeps its
// invites (P3).
const other = (id: string, i: number): string =>
    pick([HIDS, IIDS, LOG_IDS, CODES].find((kind) => kind.includes(id)) ?? UIDS, i) ?? ALICE;
const ids = (path: string): string[] => path.split("/").filter((_, i) => i % 2 === 1);
const swap = (path: string, from: string, to: string): string =>
    `/${path}/`.replace(`/${from}/`, `/${to}/`).replace(`/${from}_`, `/${to}_`).slice(1, -1);
const swapped = (d: m.Doc, from: string, to: string): m.Doc =>
    Object.fromEntries(Object.entries(d).map(([k, v]) => [k, v === from ? to : v]));

// One tweak. A write: a field's value, its name, a field dropped or added, its op, an id of its
// path, a copy under another id, the write left out or alone. A template document: a stored
// field, gone or added; an id renamed everywhere; households tombstoned; the caller's auth or uid.
function change(d: Draft, t: Tweak, paths: string[]): void {
    const w = pick(d.writes, t.at);
    const path = pick(paths, t.at) ?? "";
    const doc = d.world.get(path);
    const key = (data: m.Doc): string => pick(Object.keys(data), t.key) ?? "color";
    const reid = (p: string, id = pick(ids(p), t.key) ?? ""): string =>
        swap(p, id, other(id, t.at));
    const value = doc && pick(STORED[key(doc)] ?? [], t.v);
    const data = w?.data ?? {};
    const absent = (KEYS[w?.path.split("/").at(-2) ?? ""] ?? []).filter((k) => !(k in data));
    const extra = pick([...absent, "color"], t.key) ?? "color";
    const named = Object.keys(data).find((k) => k.endsWith("ame")); // name, displayName
    if (t.kind === "value" && w) w.data = { ...w.data, [key(w.data)]: t.value };
    if (t.kind === "name" && w && named) w.data = { ...w.data, [named]: t.name };
    if (t.kind === "drop" && w)
        w.data = Object.fromEntries(Object.entries(w.data).filter(([k]) => k !== key(w.data)));
    // An added pinned or archived is a list of the value, if a text, half of the time; an added sort one of its two.
    const lists = extra === "pinned" || extra === "archived";
    const listed = lists && t.v % 2 === 1 && typeof t.value === "string";
    const sort = extra === "sort" && t.v % 2 === 1 ? pick(STORED.sort ?? [], t.v >> 1) : undefined;
    if (t.kind === "extra" && w)
        w.data = { ...w.data, [extra]: listed ? [String(t.value)] : (sort ?? t.value) };
    if (t.kind === "alone" && w) d.writes = [w];
    if (t.kind === "op" && w) w.op = pick<Op>(["set", "update", "delete"], t.key) ?? "set";
    if (t.kind === "id" && w) w.path = reid(w.path);
    if (t.kind === "clone" && w) d.writes.push({ ...w, path: reid(w.path) });
    if (t.kind === "omit") d.writes = d.writes.filter((x) => x !== w);
    if (t.kind === "field" && doc && value !== undefined)
        d.world.set(path, { ...doc, [key(doc)]: value });
    if (t.kind === "gone") d.world.delete(path);
    if (t.kind === "add" && !doc && path) d.world.set(path, variant(path, t.key));
    if (t.kind === "auth") d.caller = { ...d.caller, auth: t.key % 2 ? "unverified" : "anonymous" };
    if (t.kind === "caller") d.caller = { ...d.caller, uid: pick(UIDS, t.key) ?? ALICE };
    for (const [p, x] of t.kind === "tomb" ? d.world : [])
        if (x.deleted === false) d.world.set(p, { ...x, deleted: true, name: "" });
    if (t.kind !== "rename") return;
    const from = pick([...new Set(paths.flatMap(ids))], t.at) ?? "";
    const to = other(from, t.key);
    const re = (p: string): string => swap(p, from, to);
    const moved = [...d.world].map(([p, x]): [string, m.Doc] =>
        paths.includes(p) ? [re(p), swapped(x, from, to)] : [p, x],
    );
    d.world = new Map(moved);
    d.writes = d.writes.map((x) => ({ ...x, path: re(x.path), data: swapped(x.data, from, to) }));
    if (d.caller.uid === from) d.caller = { ...d.caller, uid: to };
}

// Row templates; Create household (most conditions: P1, P3, P4) is drawn 3x as often, read 2x.
// Former extension points (the tombstone's soft delete, the join, M1-11's leave, remove member
// and markers) share the ninth weight, so the other templates' draws stay as #372 measured them;
// M2-07's and M2-15's templates are rows of their own (fuzz.test.ts: the reach). M2-09's item
// templates take one case in 8 by a value drawn last, so every other case is drawn as before them;
// M2-11's list delete templates take two of the other values, one case in 16; M2-17's Undo and
// anonymise two more; M2-270.2's order three more, for its many variants (fuzz-mutants.ts has their reach); M3-08's
// start and logs three more, M3-08.1's entries one, M3-08.1.1's writing them three, for their many variants; M3-09's
// share and closing one each; M3-09.1's deletes one.
// M2-270.3's `order`, drawn after it, puts an order beside some of the other cases (besides).
const ITEMS = [
    "history: delete",
    "list: share",
    "log: close",
    "entry: write",
    "entry: write",
    "entry: write",
    "list: order",
    "list: order",
    "list: history",
    "log: make",
    "log: read",
    "entry: read",
    "list: order",
    "item: undo",
    "item: anonymise",
    "list: flag",
    "list: delete",
    "item: read",
    "item: create",
    "item: update",
    "item: delete",
];
const FORMER = ["tombstone", "join", "leave", "remove member", "markers"];
const ROWS = Object.keys(TEMPLATES).filter(
    (t) => !EXTENSIONS.includes(t) && !FORMER.includes(t) && !ITEMS.includes(t),
);
const DRAWN = [...ROWS, "create household", "create household", "read"];
export const cases = fc
    .record({
        template: fc.oneof(
            { weight: 8, arbitrary: fc.constantFrom(...DRAWN) },
            { weight: 1, arbitrary: fc.constantFrom(...EXTENSIONS, ...FORMER) },
        ),
        n: fc.nat(),
        tweaks: fc.oneof(
            { weight: 2, arbitrary: fc.tuple(tweak) },
            fc.array(tweak, { maxLength: 3 }),
        ),
        // The background: documents of the planned paths, each a variant; the template's replace it.
        background: fc.array(fc.tuple(fc.constantFrom(...DOCS), fc.nat()), { maxLength: 12 }),
        item: fc.noBias(fc.nat(31)),
        order: fc.noBias(fc.nat(15)),
    })
    .map(({ item, ...c }) => ({ ...c, template: ITEMS[item - 11] ?? c.template }));
type Drawn = typeof cases extends fc.Arbitrary<infer T> ? T : never;
export type Case = Omit<Drawn, "order"> & { order?: number };
const base = (template: string): Case => ({ template, n: 0, tweaks: [], background: [] });
export const BASES = Object.keys(TEMPLATES).map(base);

// M2-270.3: the order beside any other case (8 to 15 of `order`; 0 to 7 leave it as it is): each stored list back in
// today's order with its order document kept (8) or in My order (9 to 14), then, for the list the case writes to, a move (12), another sort (13) or the document's
// delete (14); or the start (15). A sort joins the case's own update of the list, as a request writes a document once.
function besides(d: Draft, order: number): void {
    for (const [path, doc] of order > 7 && order < 15 ? [...d.world] : [])
        if (/^lists\/[^/]+$/.test(path))
            d.world
                .set(path, { ...doc, sort: order === 8 ? "KIND" : "HAND" })
                .set(`${path}/order/hand`, ORDER);
    const lid = d.writes.map((w) => /^lists\/([^/]+)/.exec(w.path)?.[1]).find((id) => id);
    if (lid === undefined || order < 12) return;
    const sort = (to: string): void => {
        const own = d.writes.find((w) => w.path === list(lid));
        if (own) own.data = { ...own.data, ...sorts(lid, to).data };
        else d.writes.push(sorts(lid, to));
    };
    if (order === 12) d.writes.push(placed(lid, MOVED));
    if (order === 13) sort("KIND");
    if (order === 14) d.writes.push(del(m.order(lid)));
    if (order === 15) d.writes.push(starts(lid));
    if (order === 15) sort("HAND");
}

export function build(c: Case): { world: m.World; caller: m.Caller; request: m.Request } {
    const make = TEMPLATES[c.template];
    if (make === undefined) throw new Error(`no template ${c.template}`);
    const d = make(c.n);
    if (c.template !== "list: order") besides(d, c.order ?? 0);
    const paths = [...d.world.keys(), ...d.writes.map((w) => w.path)];
    const background = c.background.filter(([p]) => !paths.includes(p));
    const docs = background.map(([p, n]): [string, m.Doc] => [p, variant(p, n)]);
    d.world = new Map([["config/app", { minVersionCode: 1 }], ...docs, ...d.world]);
    for (const t of c.tweaks) change(d, t, paths);
    // A request writes a document once (model.ts): a tweak that repeats a path drops the write.
    const writes = d.writes.filter((w, i) => d.writes.findIndex((x) => x.path === w.path) === i);
    return { world: d.world, caller: d.caller, request: d.read ?? { op: "commit", writes } };
}

// The SDK form of a document: the request time as a FieldValue, places as a map.
export function sdk(d: m.Doc): Record<string, unknown> {
    const now = firebase.firestore.FieldValue.serverTimestamp();
    const field = (v: m.Value): unknown =>
        v instanceof m.Fields ? sdk(v.of) : v instanceof m.Places ? v.of : v === m.NOW ? now : v;
    return Object.fromEntries(Object.entries(d).map(([k, v]) => [k, field(v)]));
}

type Query = ReturnType<ReturnType<h.Db["collection"]>["where"]>;
export function send(db: h.Db, r: m.Request): Promise<unknown> {
    if (r.op !== "commit") {
        if (r.op === "get") return db.doc(r.path).get();
        let query: Query = db.collection(r.path);
        for (const [k, v] of Object.entries(r.where ?? {})) query = query.where(k, "==", v);
        const time = r.path.endsWith("/changes") ? "at" : "since";
        if (r.from) query = query.where(time, ">=", r.from);
        return query.get();
    }
    const batch = db.batch();
    for (const { op, path, data } of r.writes)
        if (op === "delete") batch.delete(db.doc(path));
        else if (op === "set") batch.set(db.doc(path), sdk(data));
        else batch.update(db.doc(path), sdk(data));
    return batch.commit();
}

export const symbols = (_k: string, v: unknown): unknown =>
    typeof v === "symbol" ? v.toString() : v;

// Runs the property of the fuzz on `rules`: for every case the emulator's verdict must be the
// model's. A failure names both and the case built.
export async function withFuzz(
    rules: string,
    run: (property: fc.IAsyncProperty<[Case]>) => Promise<void>,
): Promise<void> {
    const env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules } });
    try {
        const clients = new Map(UIDS.map((u) => [u, h.connect(env, u)]));
        await env.clearFirestore();
        await env.withSecurityRulesDisabled(async (ctx) => {
            const admin = ctx.firestore();
            let last: string[] = []; // the documents the case before may have left
            const check = async (c: Case): Promise<void> => {
                const { world, caller, request } = build(c);
                const seed = admin.batch();
                for (const p of last) if (!world.has(p)) seed.delete(admin.doc(p));
                for (const [path, doc] of world) seed.set(admin.doc(path), sdk(doc));
                await seed.commit();
                const writes = request.op === "commit" ? request.writes.map((w) => w.path) : [];
                last = [...new Set([...world.keys(), ...writes])];
                const db = clients.get(caller.uid)?.[caller.auth];
                if (db === undefined) throw new Error(`no client for ${caller.uid}`);
                const got = await h.outcome(send(db, request));
                const want = m.decide(world, caller, request);
                if (got === want) return;
                const rows = m.explain(world, caller, request);
                const text = JSON.stringify({ caller, request, rows, world: [...world] }, symbols);
                throw new Error(`the emulator says ${got}, the model ${want}: ${text}`);
            };
            await run(fc.asyncProperty(cases, check));
        });
    } finally {
        await env.cleanup();
    }
}

// The fuzz on `rules`; a failure also names fast-check's seed and path, which replay it.
export const fuzz = (rules: string, params: fc.Parameters<[Case]>): Promise<void> =>
    withFuzz(rules, (property) => fc.assert(property, { includeErrorInReport: true, ...params }));
