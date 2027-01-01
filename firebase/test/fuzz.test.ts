import * as fc from "fast-check";
import {
    BASES,
    build,
    cases,
    ENTRIES,
    EXTENSIONS,
    fuzz,
    ORDERS,
    STRANGERS,
    type Case,
} from "./fuzz";
import { RUNS, TIMEOUT } from "./fuzz-mutants";
import * as h from "./harness";
import * as m from "./model";

// M1-06 (P17): the rules fuzz (fuzz.ts) against the model of PLAN 3.1 (model.ts): the base case of
// every template, then RUNS random cases on a new seed each time. Replay a failure with FUZZ_SEED
// and FUZZ_PATH (it prints both); FUZZ_RUNS raises the number of random cases, never below RUNS.
jest.setTimeout(TIMEOUT);

const ROWS = Object.entries(m.ROWS)
    .flatMap(([path, row]) => Object.keys(row).map((method) => `${path} ${method}`))
    .sort();

// A rule without a row, or a row without a rule, fails here: the model follows the rules.
test("the model has a row for each method an allow statement of firestore.rules grants", () => {
    expect(ROWS).toEqual(h.allowedMethods(h.RULES));
});

test("the row check sees rules the model lacks (read, write) and a row the rules lack", () => {
    const added = h.underDocuments(h.RULES, "match /x/{id} { allow read, write: if false; }");
    const methods = ["get", "list", "create", "update", "delete"].map((k) => `x/{id} ${k}`);
    expect(h.allowedMethods(added)).toEqual([...ROWS, ...methods].sort());
    const noList = h.RULES.replace("allow list: if signedIn() && readsMembers(hid);", "");
    const members = "households/{hid}/members/{uid} list";
    expect(h.allowedMethods(noList)).toEqual(ROWS.filter((r) => r !== members));
});

// A row template's base case is a request PLAN 3.1 allows; an extension point's is denied until
// its task adds the path to the rules and the model.
test.each(BASES)("the model on the base case of $template", (c) => {
    const { world, caller, request } = build(c);
    const want = EXTENSIONS.includes(c.template) ? "denied" : "allowed";
    expect(m.decide(world, caller, request)).toBe(want);
});

// Not vacuous: in a sample of the cases each row allows a request that is allowed and each row
// that can deny (all but config/app's) denies one, so a new row needs a template (fuzz.ts).
test("in a sample of the cases every row allows and denies", async () => {
    const met = new Set<string>();
    for (const c of await fc.sample(cases, { seed: 1, numRuns: 3000 })) {
        const { world, caller, request } = build(c);
        const rows = m.explain(world, caller, request);
        const allowed = rows.every((r) => r.allowed);
        for (const r of rows) if (r.allowed === allowed) met.add(`${r.row} ${String(allowed)}`);
    }
    const want = ROWS.flatMap((r) => [`${r} true`, `${r} false`]);
    expect(want.filter((w) => !met.has(w))).toEqual(["config/app get false"]);
});

// M2-14, the owner's unshare (fuzz.ts "list: rename" 17 to 20), pinned, since the random cases
// draw each variant rarely: allowed of a removed member's list by the live household's owner only.
test.each<[number, "allowed" | "denied"]>([
    [17, "allowed"],
    [18, "denied"],
    [19, "denied"],
    [20, "denied"],
])("the model on the owner's unshare, list: rename %i", (n, want) => {
    const { world, caller, request } = build({
        template: "list: rename",
        n,
        tweaks: [],
        background: [],
    });
    expect(m.decide(world, caller, request)).toBe(want);
});

// M2-12's Undo and anonymise (M2-17), each variant pinned for carol in L2 (alice's in Undo 6)
// (n = 4 * variant) and each caller of writer(n) on the base case: alice removed from H1 (1), alice
// in her own L1 (2), dan under his tombstone (3). M2-13's former members: variant 10 also by each
// other caller (41 to 43); in alice's private L1 dan's uid is a former member's too.
test.each<[string, number, "allowed" | "denied"]>([
    ...[0, 1, 2, 5, 6].map((v): [string, number, "allowed"] => ["item: undo", 4 * v, "allowed"]),
    ...[3, 4].map((v): [string, number, "denied"] => ["item: undo", 4 * v, "denied"]),
    ...[0, 1, 2, 7, 10].map((v): [string, number, "allowed"] => [
        "item: anonymise",
        4 * v,
        "allowed",
    ]),
    ...[3, 4, 5, 6, 8, 9, 11, 12].map((v): [string, number, "denied"] => [
        "item: anonymise",
        4 * v,
        "denied",
    ]),
    ["item: create", 0, "allowed"],
    ["item: create", 44, "denied"], // M2-146: the 21-character id
    ["item: anonymise", 41, "denied"],
    ["item: anonymise", 42, "allowed"],
    ["item: anonymise", 43, "denied"],
    ...["item: undo", "item: anonymise"].flatMap((t): [string, number, "allowed" | "denied"][] => [
        [t, 1, "denied"],
        [t, 2, "allowed"],
        [t, 3, "denied"],
    ]),
])("the model on %s %i", (template, n, want) => {
    const { world, caller, request } = build({ template, n, tweaks: [], background: [] });
    expect(m.decide(world, caller, request)).toBe(want);
});

// M2-197's pins and M2-199's archived lists (13 to 15), each variant of carol's users doc pinned
// (fuzz.ts), as the random cases draw each rarely.
// trace: M2-197
// trace: M2-199
test.each<["allowed" | "denied", number[]]>([
    ["allowed", [0, 1, 2, 3, 5, 12, 13]],
    ["denied", [4, 6, 7, 8, 9, 10, 11, 14, 15]],
])("the model on pins and archived lists: %s, users doc: name %j", (want, variants) => {
    for (const n of variants) {
        const { world, caller, request } = build({
            template: "users doc: name",
            n,
            tweaks: [],
            background: [],
        });
        expect([n, m.decide(world, caller, request)]).toEqual([n, want]);
    }
});

// M2-270.3, My order: each variant of "list: order" (fuzz.ts, ORDERS) by carol, a member (n = 4 * variant), and
// those a stranger tries (1 in 4 * variant + 1), as the random cases draw each rarely.
// trace: M2-270.3 ITEM-08.12
test("the model on My order: every variant, and the same by someone who cannot see the list", () => {
    const decided = (n: number): string => {
        const { world, caller, request } = build({
            ...{ template: "list: order", n, tweaks: [], background: [] },
        });
        return m.decide(world, caller, request);
    };
    for (const [v, [what, want]] of ORDERS.entries())
        expect([what, decided(4 * v)]).toEqual([what, want]);
    for (let v = 0; v < STRANGERS; v++) expect([v, decided(4 * v + 1)]).toEqual([v, "denied"]);
});

// M2-270.3: what the generator puts beside another case (besides in fuzz.ts), pinned, as the random cases draw each
// rarely: with `order` 12 to 15 a move, another sort, the document's delete and the start, each in carol's batch.
// trace: M2-270.3
test.each<[string, string, number, string]>([
    ["an item's rename", "item: update", 4, "allowed allowed denied allowed"],
    ["a counted tick", "item: update", 0, "allowed denied denied denied"],
    ["an item's create", "item: create", 0, "allowed denied denied denied"],
    ["an item's delete", "item: delete", 0, "allowed denied denied denied"],
    ["a stop-share", "list: rename", 8, "allowed denied denied denied"],
    ["a page of a list's delete", "list: delete", 4, "denied denied allowed denied"],
    // The list's delete stands in for its other sort: a request writes a document once.
    ["the list's delete with its items", "list: delete", 12, "denied allowed allowed denied"],
])("the model on a write of the order beside %s", (_what, template, n, want) => {
    const verdicts = [12, 13, 14, 15].map((order) => {
        const { world, caller, request } = build({
            template,
            n,
            tweaks: [],
            background: [],
            order,
        });
        return m.decide(world, caller, request);
    });
    expect(verdicts.join(" ")).toBe(want);
});

// The random cases draw every value of `order`, so what besides puts beside a case is drawn too (R2-01).
// trace: M2-270.3
test("the random cases draw each order beside them", async () => {
    const sampled = await fc.sample(cases, { seed: 1, numRuns: 500 });
    const drawn = new Set(sampled.map((c) => c.order));
    expect([...drawn].sort((a, b) => a - b)).toEqual([...Array(16).keys()]);
});

// The lists the generator stores beside a case: as they were, back in today's order (K7) or in My order.
// trace: M2-270.3
test.each<[number, string | undefined]>([
    [0, undefined],
    [8, "KIND"],
    [9, "HAND"],
    [14, "HAND"],
    [15, undefined],
])("the lists beside a case with order %i are stored with sort %s", (order, sort) => {
    const { world } = build({
        ...{ template: "item: update", n: 4, tweaks: [], background: [], order },
    });
    const lists = [...world].filter(([path]) => /^lists\/[^/]+$/.test(path));
    expect(lists).toHaveLength(3);
    for (const [path, doc] of lists)
        expect([doc.sort, world.has(`${path}/order/hand`)]).toEqual([sort, sort !== undefined]);
});

// M3-08's variants (fuzz.ts), pinned for carol in L2; "log: read" from 384 on is of the list made again. M3-08.1's
// entries: also bob, its creator (n + 2), and alice, removed from H1 (n + 1); from 384 on made again too. M3-09's share
// and closing: also the other callers (n + 1 to n + 3), as M3-09.1's deletes: alice, the creator of L1, is n + 2.
// trace: M3-08
// trace: M3-09
// trace: M3-09.1
// trace: M3-08.1
test.each<[string, number[], number[]]>([
    ["list: history", [0], [4, 8, 12, 16, 20]],
    ["list: share", [0], [1, 2, 3, 4, 8, 12, 16, 20, 24, 28]],
    ["log: close", [0, 1, 2, 3, 4, 6, 10, 13], [5, 7, 8, 9, 12, 16, 20, 24, 28, 32, 36, 40]],
    [
        "history: delete",
        [0, 2, 6, 8, 10, 14, 24, 26, 30, 40, 42, 48, 50],
        [1, 3, 4, 9, 12, 16, 18, 20, 22, 25, 27, 28, 32, 34, 36, 38, 41, 43, 44, 46, 49, 51],
    ],
    ["log: make", [0], [4, 8, 12, 16, 20, 24, 28, 32]],
    ["log: read", [0, 48, 64, 80, 96, 432], [16, 32, 112, 384, 448, 480]],
    ["entry: read", [0, 16, 32, 48, 80, 112], [64, 96]],
    ["entry: read", [2, 18, 50, 82, 98, 114, 386, 498], [34, 66, 402, 482]],
    ["entry: read", [49, 65], [1, 17, 33, 81, 97, 113]],
])("the model on the variants of %s", (template, allowed, denied) => {
    const got = [...allowed, ...denied].filter((n) => {
        const { world, caller, request } = build({ template, n, tweaks: [], background: [] });
        return m.decide(world, caller, request) === "allowed";
    });
    expect(got).toEqual(allowed);
});

// The variants of M3-08.1.1, M3-08.1.1.1, M3-08.1.2 and M3-19, each by carol, a member of L2, and by alice, removed from H1.
// trace: M3-08.1.1
// trace: M3-08.1.1.1
// trace: M3-08.1.2
// trace: M3-19
test("the model on writing an entry: every variant, and none by a former member", () => {
    const decided = (n: number): string => {
        const { world, caller, request } = build({
            ...{ template: "entry: write", n, tweaks: [], background: [] },
        });
        return m.decide(world, caller, request);
    };
    for (const [v, [want, ...what]] of ENTRIES.entries())
        expect([what, decided(4 * v), decided(4 * v + 1)]).toEqual([what, want, "denied"]);
});

// R1-01: an Undo variant whose adder only addedBy's creator operand admits: the list's creator,
// not the caller, with no member doc in its sharedWith household; the model allows it.
test("the Undo template restores a list's creator who is no member, and the model allows it", () => {
    const only = [0, 1, 2, 3, 4, 5, 6, 7]
        .map((v) => 4 * v)
        .filter((n) => {
            const { world, caller, request } = build({
                template: "item: undo",
                n,
                tweaks: [],
                background: [],
            });
            const [create, count] = request.op === "commit" ? request.writes : [];
            const stored = world.get(count?.path ?? "");
            const by = create?.data.createdBy;
            const hid = stored?.sharedWith;
            const member = typeof hid === "string" && world.has(m.member(hid, String(by)));
            const creator = by === stored?.createdBy && by !== caller.uid && !member;
            return creator && m.decide(world, caller, request) === "allowed";
        });
    expect(only).not.toEqual([]);
});

test("the emulator and the model agree on every case", async () => {
    const { FUZZ_SEED: seed, FUZZ_PATH: path, FUZZ_RUNS: runs } = process.env;
    const examples = BASES.map((c): [Case] => [c]);
    const numRuns = Math.max(RUNS, Number(runs) || 0);
    await fuzz(h.RULES, { numRuns, examples, ...(seed ? { seed: Number(seed), path } : {}) });
});

// The fuzz draws no -0 and no fraction, so the model's whole numbers on Create list (R1-01, R1-02)
// are pinned here: the rules deny each of these (lists.test.ts).
test.each<[string, m.Doc]>([
    ["an itemCount of -0, a double", { itemCount: -0 }],
    ["a haveCount of -0, a double", { haveCount: -0 }],
    ["a schemaVersion of -0, a double", { schemaVersion: -0 }],
    ["a schemaVersion of 1.5", { schemaVersion: 1.5 }],
    ["a schemaVersion of 2 ** 53, which the SDK sends as a double", { schemaVersion: 2 ** 53 }],
])("the model denies a list create with %s", (_what, changed) => {
    const list: m.Doc = {
        kind: "PLAIN",
        name: "Food",
        createdBy: "alice",
        sharedWith: null,
        schemaVersion: 1,
        createdAt: m.NOW,
        updatedAt: m.NOW,
        itemCount: 0,
        haveCount: 0,
    };
    const caller: m.Caller = { uid: "alice", auth: "verified" };
    const write = (data: m.Doc): m.Request => ({
        op: "commit",
        writes: [{ op: "set", path: "lists/Kq3ZtW9xLm2RbV7nPc4D", data }],
    });
    expect(m.decide(new Map(), caller, write(list))).toBe("allowed");
    expect(m.decide(new Map(), caller, write({ ...list, ...changed }))).toBe("denied");
});

// The same for a rename (R2-01, S2-01): a count or schemaVersion resent as -0 on a stored 0 changes
// no key (affectedKeys(), and the model's only(), compare values), so the type checks deny it.
test.each<[string, m.Doc]>([
    ["itemCount", { itemCount: -0 }],
    ["haveCount", { haveCount: -0 }],
    ["schemaVersion", { schemaVersion: -0 }],
])("the model denies a rename plus %s resent as -0, a double", (_what, changed) => {
    const path = "lists/Kq3ZtW9xLm2RbV7nPc4D";
    const stored: m.Doc = {
        kind: "PLAIN",
        name: "Food",
        createdBy: "alice",
        sharedWith: null,
        schemaVersion: 0,
        createdAt: m.T0,
        updatedAt: m.T0,
        itemCount: 0,
        haveCount: 0,
    };
    const caller: m.Caller = { uid: "alice", auth: "verified" };
    const rename = (data: m.Doc): m.Request => ({
        op: "commit",
        writes: [{ op: "update", path, data: { name: "Fish", updatedAt: m.NOW, ...data } }],
    });
    const world = new Map([[path, stored]]);
    expect(m.decide(world, caller, rename({}))).toBe("allowed");
    expect(m.decide(world, caller, rename(changed))).toBe("denied");
});

// The same for the anonymise and an item's years (#1602). The SDK sends only -0 as a double, so the
// stored years are 0 here; undo-anonymise.test.ts resends real years to the rules as doubles.
// trace: M2-308
test.each(m.YEARS)("the model denies an anonymise plus %s resent as -0, a double", (key) => {
    const [list, path] = ["lists/Kq3ZtW9xLm2RbV7nPc4D", `items/${h.itemId("i1")}`];
    const stored: m.Doc = {
        ...{ name: "Alien", have: false, createdBy: "alice", createdAt: m.T0 },
        ...{ updatedAt: m.T0, updatedBy: "alice", releaseYear: 0, reReleaseYear: 0 },
    };
    const caller: m.Caller = { uid: "alice", auth: "verified" };
    const anonymise = (data: m.Doc): m.Request => ({
        op: "commit",
        writes: [{ op: "update", path: `${list}/${path}`, data: { createdBy: null, ...data } }],
    });
    const decide = (item: m.Doc, data: m.Doc): string => {
        const films: m.Doc = { kind: "COLLECTION", createdBy: "alice", sharedWith: null };
        const world = new Map([
            [list, films],
            [`${list}/${path}`, item],
        ]);
        return m.decide(world, caller, anonymise(data));
    };
    expect(decide(stored, {})).toBe("allowed");
    expect(decide(stored, { [key]: -0 })).toBe("denied");
    expect(decide({ ...stored, [key]: -0 }, {})).toBe("allowed"); // a double stored before may stay
});

// #996: the model takes a counted create only under an id of the auto-id shape, as the rules do
// (items.test.ts); the fuzz's id tweaks reach the bounds.
// trace: M2-146
test.each<[string, string, "allowed" | "denied"]>([
    ["an auto-id", "Vc6JrT8sNy5HdJ1wGe9A", "allowed"],
    ["19 characters", "c6JrT8sNy5HdJ1wGe9A", "denied"],
    ["21 characters", "Vc6JrT8sNy5HdJ1wGe9Ax", "denied"],
    ["a _", "c6JrT8sNy5HdJ1wGe9A_", "denied"],
])("the model on a counted create under an id of %s", (_what, iid, want) => {
    const { world, caller, request } = build({
        template: "item: create",
        n: 0,
        tweaks: [],
        background: [],
    });
    if (request.op !== "commit") throw new Error("no commit");
    const writes = request.writes.map((w) =>
        w.op === "set"
            ? { ...w, path: w.path.replace(/[^/]+$/, iid) }
            : { ...w, data: { ...w.data, countedItem: iid } },
    );
    expect(m.decide(world, caller, { op: "commit", writes })).toBe(want);
});

// A count the fuzz writes as the request time (seed 3 found it): the model's arithmetic treats it as
// no number and denies, as the rules do, instead of throwing on the symbol.
test.each(["itemCount", "haveCount"])("the model denies a counted create with %s now", (key) => {
    const [lid, path] = ["Kq3ZtW9xLm2RbV7nPc4D", "lists/Kq3ZtW9xLm2RbV7nPc4D"];
    const stored: m.Doc = {
        ...{ kind: "PLAIN", name: "Food", createdBy: "alice", sharedWith: null },
        ...{ schemaVersion: 1, createdAt: m.T0, updatedAt: m.T0, itemCount: 0, haveCount: 0 },
    };
    const caller: m.Caller = { uid: "alice", auth: "verified" };
    const added: m.Doc = {
        ...{ name: "Milk", have: false, createdBy: "alice", createdAt: m.NOW },
        ...{ updatedAt: m.NOW, updatedBy: "alice" },
    };
    const create = (counts: m.Doc): m.Request => ({
        op: "commit",
        writes: [
            { op: "set", path: `${path}/items/${h.itemId("i1")}`, data: added },
            {
                op: "update",
                path,
                data: { countedItem: h.itemId("i1"), updatedAt: m.NOW, ...counts },
            },
        ],
    });
    const world = new Map([[`lists/${lid}`, stored]]);
    expect(m.decide(world, caller, create({ itemCount: 1, haveCount: 0 }))).toBe("allowed");
    expect(m.decide(world, caller, create({ itemCount: 1, haveCount: 0, [key]: m.NOW }))).toBe(
        "denied",
    );
});

// The hand-over as today's app sends it (0), with createdBy emptied (1) and with another id there (2).
// trace: M2-346
test("the model lets a hand-over empty createdBy, and nothing else there", () => {
    const got = [0, 1, 2].map((n) => {
        const { world, caller, request } = build({
            ...{ template: "transfer", n, tweaks: [], background: [] },
        });
        return m.decide(world, caller, request);
    });
    expect(got).toEqual(["allowed", "allowed", "denied"]);
});

// The household's invite count in the owner's two updates, as the rename's counts above: -0 on a stored 0
// changes no key. invite-count-whole.test.ts resends a real count to the rules as a double.
// trace: M2-325
test.each<[string, m.Doc, m.Write[]]>([
    [
        "transfer",
        { ownerUid: "bob" },
        [
            { op: "update", path: m.member("h1", "alice"), data: { role: "member" } },
            { op: "update", path: m.member("h1", "bob"), data: { role: "owner" } },
        ],
    ],
    ["soft delete", { deleted: true, name: "", createdBy: null }, []],
])("the model denies a %s plus invitesInWindow resent as -0, a double", (_what, data, roles) => {
    const home: m.Doc = {
        ...{ name: "Home", createdBy: "alice", createdAt: m.T0, ownerUid: "alice", deleted: false },
        ...{ inviteWindow: m.T0, invitesInWindow: 0, countedInvite: m.countedInvite("a code") },
    };
    const caller: m.Caller = { uid: "alice", auth: "verified" };
    const decide = (stored: m.Doc, more: m.Doc): string => {
        const world = new Map<string, m.Doc>([
            [m.household("h1"), stored],
            [m.member("h1", "alice"), { role: "owner", displayName: "Alice", joinedAt: m.T0 }],
            [m.member("h1", "bob"), { role: "member", displayName: "Bob", joinedAt: m.T0 }],
        ]);
        const path = m.household("h1");
        const writes: m.Write[] = [{ op: "update", path, data: { ...data, ...more } }, ...roles];
        return m.decide(world, caller, { op: "commit", writes });
    };
    expect(decide(home, {})).toBe("allowed");
    expect(decide(home, { invitesInWindow: -0 })).toBe("denied");
    expect(decide({ ...home, invitesInWindow: -0 }, {})).toBe("allowed"); // one stored before may stay
});
