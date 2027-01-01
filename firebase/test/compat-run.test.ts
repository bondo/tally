import * as path from "node:path";
import firebase from "firebase/compat/app";
import * as c from "./compat";
import * as h from "./harness";

// M2-77 (owner decision 7577984652 item 1, docs/TESTING.md section 10): every write-shape fixture at or above the
// supported floor runs against firebase/firestore.rules, allowed as its actor and denied as a non-member and as an
// unverified token. The negative cases run on a copy of the rules made here, never the real file.
// trace: M2-77.3
const DIR = path.join(__dirname, "compat");
const ALL = c.loadShapeSets(DIR);
const FLOOR = c.readFloor(DIR);
const ITEM_KEYS = ".concat(['releaseYear', 'reReleaseYear'])";
// Rules that drop a field compat-1 writes (an item's reReleaseYear), so the create of an item is denied.
const DROPPED = h.RULES.replace(ITEM_KEYS, ".concat(['releaseYear'])");
// A later shape set without that field: what the app would write after the field was retired.
const FIRST = ALL.slice(0, 1);
const LATER: c.ShapeSet = {
    shapeSet: "compat-2",
    writes: FIRST.flatMap((x) => x.writes).map((w) =>
        w.id === "item.create" || w.id === "item.create.had"
            ? {
                  ...w,
                  fields: Object.fromEntries(
                      Object.entries(w.fields).filter(([k]) => k !== "reReleaseYear"),
                  ),
              }
            : w,
    ),
};
const CREATE = ["item.create"];
// The rows of item.create that write a reReleaseYear, which DROPPED denies: as its actor and ten of FORMS (on a private
// list, one of a deleted household or one in My order, a name at the limit and of one code point, the last item, the
// first and last year, a re-release year alone or before the release year).
const DROPPED_ROWS = 11;
// Alice and bob, each verified and not, zed, and the one with rules off.
const CLIENTS = 6;
const DENY_ROWS = [
    "as a non-member on the actor's documents",
    "as a non-member on its own uid",
    "as an unverified token",
];
// Each of the three deny rows of one write, and nothing else, failed.
const expectDenyRows = (failures: string[], write: string): void => {
    expect(failures).toHaveLength(DENY_ROWS.length);
    for (const [i, row] of DENY_ROWS.entries())
        expect(failures[i]).toContain(`${write} ${row}: expected denied`);
};

test("the dropped-field copy of the rules differs from the real rules", () => {
    expect(DROPPED).not.toBe(h.RULES);
});

test("the floor names a shape set that exists, and the first one is compat-1", () => {
    expect(ALL.map((s) => s.shapeSet)[0]).toBe("compat-1");
    expect(c.setsFrom(ALL, FLOOR.shapeSet).length).toBeGreaterThan(0);
});

test(
    "compat-1 passes on today's rules: allowed as its actor, denied as a non-member and as an unverified token",
    async () => {
        expect(await c.runCompat(h.RULES, c.setsFrom(ALL, FLOOR.shapeSet))).toEqual([]);
    },
    5 * h.SETUP_TIMEOUT,
);

// trace: M2-392
// A new client costs a new connection to the emulator, so one per row was most of the time of the run above (#1773).
test(
    "a run opens one client for each caller and one with rules off, not new ones for each row",
    async () => {
        const opened = jest.spyOn(firebase, "initializeApp");
        try {
            const only = ["list.rename", "item.tick"];
            expect(await c.runCompat(h.RULES, FIRST, { only })).toEqual([]);
            // More rows than clients, or the bound below would say nothing.
            const rows = c.FORMS.filter((f) => f.groups.some((g) => only.includes(g))).length;
            expect(rows).toBeGreaterThan(CLIENTS);
            expect(opened.mock.calls).toHaveLength(CLIENTS);
        } finally {
            opened.mockRestore();
        }
    },
    h.SETUP_TIMEOUT,
);

test(
    "a rule that drops a field compat-1 writes fails the suite and names the fixture and the write",
    async () => {
        const failures = await c.runCompat(DROPPED, ALL.slice(0, 1), { only: CREATE });
        expect(failures).toHaveLength(DROPPED_ROWS);
        for (const f of failures) {
            expect(f).toContain("compat-1");
            expect(f).toContain("item.create");
            expect(f).toContain("allowed");
            // M2-382.4: the SDK's warning for a denial is no longer printed, so the line keeps the reason.
            expect(f).toMatch(/PERMISSION_DENIED:.*@ L\d+/);
        }
    },
    h.SETUP_TIMEOUT,
);

test(
    "the same copy passes when the floor is above that fixture, and the fixture below the floor is not run",
    async () => {
        const sets = [...ALL.slice(0, 1), LATER];
        expect(c.setsFrom(sets, "compat-2").map((s) => s.shapeSet)).toEqual(["compat-2"]);
        expect(await c.runCompat(DROPPED, c.setsFrom(sets, "compat-2"), { only: CREATE })).toEqual(
            [],
        );
        // In either order, so both sets are run.
        for (const both of [sets, [...sets].reverse()])
            expect(
                await c.runCompat(DROPPED, c.setsFrom(both, "compat-1"), { only: CREATE }),
            ).toHaveLength(DROPPED_ROWS);
    },
    h.SETUP_TIMEOUT,
);

test("a floor naming a missing shape set fails", () => {
    expect(() => c.setsFrom(ALL, "compat-99")).toThrow("compat-99");
    expect(() => c.setsFrom(ALL, "floor")).toThrow("floor");
});

test(
    "a rule that opens a write to everyone fails the deny cases",
    async () => {
        const open = h.RULES.replace(
            "allow update: if signedIn() && updatesList(lid);",
            "allow update: if true;",
        );
        expect(open).not.toBe(h.RULES);
        const failures = await c.runCompat(open, ALL.slice(0, 1), { only: ["list.rename"] });
        expectDenyRows(failures, "list.rename");
    },
    h.SETUP_TIMEOUT,
);

test(
    "a rule that drops the membership check fails the non-member row, not only an impersonation",
    async () => {
        const rules = h.RULES.replace("\n        && followsList(list);", ";");
        expect(rules).not.toBe(h.RULES);
        const failures = await c.runCompat(rules, FIRST, { only: ["item.edit"] });
        expect(failures.join("\n")).toMatch(
            /item\.edit as a non-member on its own uid: expected denied/,
        );
    },
    h.SETUP_TIMEOUT,
);

test(
    "a rule that drops the null adder fails the alternative write that uses it",
    async () => {
        const rules = h.RULES.replace("uid == null || ", "");
        expect(rules).not.toBe(h.RULES);
        const failures = await c.runCompat(rules, FIRST, { only: ["item.undo"] });
        expect(failures.join("\n")).toMatch(
            /item\.undo\.noAdder \+ item\.undo\.list as its actor: expected allowed/,
        );
    },
    h.SETUP_TIMEOUT,
);

test(
    "a signedIn() without the email_verified check fails the unverified-token row",
    async () => {
        const rules = h.RULES.replace(" && request.auth.token.email_verified == true", "");
        expect(rules).not.toBe(h.RULES);
        const failures = await c.runCompat(rules, FIRST, { only: ["list.rename"] });
        expect(failures.join("\n")).toMatch(/list\.rename as an unverified token: expected denied/);
    },
    h.SETUP_TIMEOUT,
);

test(
    "a rule that opens the create of an item to everyone fails the row of that write sent alone",
    async () => {
        const rules = h.RULES.replace(
            "allow create: if signedIn() && createsItem(lid, iid);",
            "allow create: if true;",
        );
        expect(rules).not.toBe(h.RULES);
        const failures = await c.runCompat(rules, FIRST, { only: ["item.create"] });
        expectDenyRows(failures, "item.create + item.create.list [alone: item.create]");
    },
    h.SETUP_TIMEOUT,
);

// The second write of the batch: sent with the first one's fields it would be denied for them, and the row stay green.
test(
    "a rule that opens a list's count to everyone fails the row of that write sent alone, with its own fields",
    async () => {
        const rules = h.RULES.replace(
            "allow update: if signedIn() && updatesList(lid);",
            "allow update: if request.resource.data.diff(resource.data).affectedKeys().hasOnly(['countedItem', 'itemCount', 'updatedAt']);",
        );
        expect(rules).not.toBe(h.RULES);
        const failures = await c.runCompat(rules, FIRST, { only: ["item.create"] });
        expectDenyRows(failures, "item.create + item.create.list [alone: item.create.list]");
    },
    h.SETUP_TIMEOUT,
);

test("a stranger may join with the code, so its own-uid row is skipped, and the stranger has a users doc", () => {
    expect(c.SELF_SERVICE.has("household.join")).toBe(true);
    expect(c.BASE["users/zed"]).toEqual({ householdId: null });
});

test(
    "an invite goes out with the expiry the app sends, so a tighter bound fails both invite creates",
    async () => {
        const rules = h.RULES.replace("duration.value(7, 'd')", "duration.value(1, 'd')");
        expect(rules).not.toBe(h.RULES);
        const only = ["invite.create.window", "invite.create.counted"];
        const failures = (await c.runCompat(rules, FIRST, { only })).join("\n");
        expect(failures).toMatch(/invite\.create \+ invite\.create\.window as its actor/);
        expect(failures).toMatch(
            /invite\.createCounted \+ invite\.createCounted\.household as its actor/,
        );
    },
    h.SETUP_TIMEOUT,
);

test(
    "an item edit changes the year, so a rule that only lets an edit clear it fails",
    async () => {
        const rules = h.RULES.replace(
            "&& validItem(item)\n        && ((!flips",
            "&& validItem(item)\n        && (!changed.hasAny(['releaseYear']) || !('releaseYear' in item))\n        && ((!flips",
        );
        expect(rules).not.toBe(h.RULES);
        const failures = await c.runCompat(rules, FIRST, { only: ["item.edit"] });
        expect(failures.join("\n")).toMatch(/item\.edit as its actor: expected allowed/);
    },
    h.SETUP_TIMEOUT,
);

test(
    "a shape set that retypes an overridden field is refused, naming the write and the field",
    async () => {
        const retyped: c.ShapeSet = {
            shapeSet: "compat-2",
            writes: FIRST.flatMap((x) => x.writes).map((w) =>
                w.id === "list.flagDeleting"
                    ? { ...w, fields: { ...w.fields, deleting: "serverTimestamp" } }
                    : w,
            ),
        };
        await expect(
            c.runCompat(h.RULES, [retyped], { only: ["list.flagDeleting"] }),
        ).rejects.toThrow("list.flagDeleting.deleting");
    },
    h.SETUP_TIMEOUT,
);

test.each([
    [
        "a field type the runner does not know",
        "list.rename",
        { fields: { name: "list" } },
        "list.rename.name",
    ],
    ["one batch with several actors", "item.tick.list", { actor: "creator" as const }, "item.tick"],
])(
    "%s is refused, not sent as something else",
    async (_what, id, change, named) => {
        const writes = FIRST.flatMap((x) => x.writes).map((w) =>
            w.id === id ? { ...w, ...change } : w,
        );
        await expect(
            c.runCompat(h.RULES, [{ shapeSet: "compat-2", writes }], {
                only: [named.replace(".name", "")],
            }),
        ).rejects.toThrow(named);
    },
    h.SETUP_TIMEOUT,
);

// trace: M2-197.1.2
test(
    "compat-2's pin and unpin are sent, and rules from before pinned fail their rows",
    async () => {
        const sets = ALL.filter((s) => s.shapeSet === "compat-2");
        const only = ["user.pin", "user.unpin"];
        expect(sets.flatMap((s) => c.sentWrites(s))).toEqual(expect.arrayContaining(only));
        expect(await c.runCompat(h.RULES, sets, { only })).toEqual([]);
        const keys = "affectedKeys().hasOnly(['householdId', 'name', 'pinned', 'archived'])";
        expect(h.RULES.split(keys)).toHaveLength(2);
        const rules = h.RULES.replace(keys, keys.replace("'pinned', ", ""));
        const failures = await c.runCompat(rules, sets, { only });
        expect(failures.map((f) => f.split(": expected allowed")[0])).toEqual([
            "compat-2 user.pin as its actor",
            "compat-2 user.pin by someone without a household",
            "compat-2 user.pin of someone with archived lists",
            "compat-2 user.pin onto 499 pins, the last the limit allows",
            "compat-2 user.unpin as its actor",
            "compat-2 user.unpin by someone without a household",
            "compat-2 user.unpin of someone with archived lists",
        ]);
    },
    h.SETUP_TIMEOUT,
);

// trace: M2-199.1.2.1
test(
    "compat-3's archive and bring back are sent, and rules from before archived fail their rows",
    async () => {
        const sets = ALL.filter((s) => s.shapeSet === "compat-3");
        const only = ["user.archive", "user.unarchive"];
        expect(sets.flatMap((s) => c.sentWrites(s))).toEqual(expect.arrayContaining(only));
        expect(await c.runCompat(h.RULES, sets, { only })).toEqual([]);
        const keys = "affectedKeys().hasOnly(['householdId', 'name', 'pinned', 'archived'])";
        expect(h.RULES.split(keys)).toHaveLength(2);
        const rules = h.RULES.replace(keys, keys.replace(", 'archived'", ""));
        const failures = await c.runCompat(rules, sets, { only });
        expect(failures.map((f) => f.split(": expected allowed")[0])).toEqual([
            "compat-3 user.archive as its actor",
            "compat-3 user.archive by someone without a household",
            "compat-3 user.archive onto 499 archived lists, the last the limit allows",
            "compat-3 user.archive of a pinned list",
            "compat-3 user.unarchive as its actor",
            "compat-3 user.unarchive by someone without a household",
            "compat-3 user.unarchive of a pinned list",
        ]);
    },
    h.SETUP_TIMEOUT,
);

// trace: M2-270.6
test(
    "compat-4's start, sort and moves are sent, and rules without one of them fail each of its rows",
    async () => {
        const sets = ALL.filter((s) => s.shapeSet === "compat-4");
        const only = ORDERS;
        expect(sets.flatMap((s) => c.sentWrites(s))).toEqual(
            expect.arrayContaining([...only, "order.start.list"]),
        );
        expect(await c.runCompat(h.RULES, sets, { only })).toEqual([]);
        for (const [needle, off, groups] of [
            ["&& after.sort in ['HAND', 'KIND']", "&& false", ["order.start", "list.sort"]],
            [
                "return order.keys().hasAll(",
                "return false && order.keys().hasAll(",
                ["order.start"],
            ],
            ["hasOnly(['placed']) &&", "hasOnly(['placed']) && false &&", MOVES],
        ] as const) {
            expect(h.RULES.split(needle)).toHaveLength(2);
            const failures = await c.runCompat(h.RULES.replace(needle, off), sets, {
                only: [...groups],
            });
            const rows = sets
                .flatMap((s) => c.groups(s))
                .filter((g) => groups.some((x) => x === g.key))
                .flatMap((g) => [
                    `compat-4 ${g.name} as its actor`,
                    ...c.FORMS.filter((f) => f.groups.includes(g.key)).map(
                        (f) => `compat-4 ${g.name} ${f.name}`,
                    ),
                ]);
            expect(rows.length).toBeGreaterThan(groups.length);
            expect(failures.map((f) => f.split(": expected allowed")[0])).toEqual(rows);
        }
    },
    h.SETUP_TIMEOUT,
);

// trace: M2-270.7
test(
    "compat-5 deletes a list with its order in one batch, and a rule that keeps the order fails its rows alone",
    async () => {
        const sets = ALL.filter((s) => ["compat-4", "compat-5"].includes(s.shapeSet));
        const only = ["list.delete"];
        expect(await c.runCompat(h.RULES, sets, { only })).toEqual([]);
        const needle = "return deleting(list) && followsList(list);";
        expect(h.RULES.split(needle)).toHaveLength(2);
        const failures = await c.runCompat(h.RULES.replace(needle, "return false;"), sets, {
            only,
        });
        const forms = c.FORMS.filter((f) => f.groups.includes("list.delete"));
        expect(forms.map((f) => f.name)).toContain("on a list in My order");
        expect(failures.map((f) => f.split(": expected allowed")[0])).toEqual([
            "compat-5 list.delete + list.delete.order as its actor",
            ...forms.map((f) => `compat-5 list.delete + list.delete.order ${f.name}`),
        ]);
    },
    h.SETUP_TIMEOUT,
);

// trace: M2-347
test(
    "compat-6's hand-over is sent, and rules from before M2-346 fail each row that empties createdBy",
    async () => {
        const sets = ALL.filter((s) => s.shapeSet === "compat-6");
        const only = ["household.transfer"];
        expect(sets.flatMap((s) => c.sentWrites(s))).toContain("household.transfer.household");
        expect(await c.runCompat(h.RULES, sets, { only })).toEqual([]);
        const emptied = `
                || (after.createdBy == null && changed.hasOnly(['ownerUid', 'createdBy'])))`;
        expect(h.RULES.split(emptied)).toHaveLength(2);
        const failures = await c.runCompat(h.RULES.replace(emptied, ")"), sets, { only });
        const rows = sets
            .flatMap((s) => c.groups(s))
            .filter((g) => g.key === "household.transfer")
            .flatMap((g) => [
                `compat-6 ${g.name} as its actor`,
                ...c.FORMS.filter((f) => f.groups.includes(g.key) && f.name !== EMPTIED).map(
                    (f) => `compat-6 ${g.name} ${f.name}`,
                ),
            ]);
        expect(rows.length).toBeGreaterThan(1);
        expect(failures.map((f) => f.split(": expected allowed")[0])).toEqual(rows);
    },
    h.SETUP_TIMEOUT,
);

// trace: M3-12
test(
    "compat-7's share of a list with a history is sent, and compat-1's is denied there and still passes without one",
    async () => {
        const seventh = ALL.filter((s) => s.shapeSet === "compat-7");
        const only = ["list.share.history"];
        expect(seventh.flatMap((s) => c.sentWrites(s))).toEqual(
            expect.arrayContaining([...only, "list.share"]),
        );
        expect(await c.runCompat(h.RULES, seventh, { only: [...only, "list.share"] })).toEqual([]);
        // The share as every version before sends it, on the same lists (M3.md H13).
        const older = seventh.map((s) => ({
            ...s,
            writes: s.writes
                .filter((w) => w.id === "list.share")
                .map((w) => ({ ...w, id: "list.share.history" })),
        }));
        const failures = await c.runCompat(h.RULES, older, { only });
        const forms = c.FORMS.filter((f) => f.groups.includes("list.share.history"));
        expect(forms.map((f) => f.name)).toContain("again, after a stop sharing");
        expect(failures.map((f) => f.split(": expected allowed")[0])).toEqual([
            "compat-7 list.share.history as its actor",
            ...forms.map((f) => `compat-7 list.share.history ${f.name}`),
        ]);
    },
    h.SETUP_TIMEOUT,
);

// trace: M3-12.1
test(
    "compat-8 deletes a list's history, and a list with one goes only once that is said, as no older app says",
    async () => {
        const eighth = ALL.filter((s) => s.shapeSet === "compat-8");
        const only = ["list.delete.history", "list.clearHistory", "list.delete"];
        expect(eighth.flatMap((s) => c.sentWrites(s))).toEqual(
            expect.arrayContaining(["list.delete.entry", "list.delete.log", ...only.slice(1)]),
        );
        expect(await c.runCompat(h.RULES, eighth, { only })).toEqual([]);
        // The list delete of every version before, right after its items (M3.md H11).
        const older = ALL.filter((s) => s.shapeSet === "compat-7").map((s) => ({
            ...s,
            writes: s.writes
                .filter((w) => (w.batch ?? w.id) === "list.delete")
                .map((w) => ({ ...w, batch: "list.clearHistory" })),
        }));
        const failures = await c.runCompat(h.RULES, older, { only });
        const forms = c.FORMS.filter((f) => f.groups.includes("list.clearHistory"));
        expect(failures.map((f) => f.split(": expected allowed")[0])).toEqual([
            "compat-7 list.delete + list.delete.order as its actor",
            ...forms.map((f) => `compat-7 list.delete + list.delete.order ${f.name}`),
        ]);
    },
    h.SETUP_TIMEOUT,
);

// trace: M3-15.3
// trace: M3-15
test(
    "compat-9 starts a history, makes a log and writes each entry with its change, and a rule without one kind fails it",
    async () => {
        const ninth = ALL.filter((s) => s.shapeSet === "compat-9");
        const only = ["history.start", "history.log", ...ENTRIES];
        expect(await c.runCompat(h.RULES, ninth, { only })).toEqual([]);
        const sent = ninth.flatMap((s) => c.sentWrites(s)).filter((w) => w.includes(".entry"));
        const both = "entry.before == null || entry.after == null ||";
        const adder = "getAfter(itemDoc(lid, entry.item)).data.createdBy";
        const restored = `entry.before != null || !('undoes' in entry) || ${adder}`;
        const kinds: Record<string, string> = {
            "history.add.entry": "entry.before != null || 'undoes' in entry",
            "history.restore.entry": `${restored} != null`,
            "history.restore.entry.mine": `${restored} == null`,
            "history.edit.entry": `${both} !('reReleaseYear' in entry.after)`,
            "history.clearYear.entry": `${both} entry.after.keys().hasAll(entry.before.keys())`,
            "history.tick.entry": `${both} !('have' in entry.after)`,
            "history.remove.entry": "entry.after != null || 'mine' in entry",
            "history.remove.entry.mine": "!('mine' in entry)",
            "history.undo.entry": `${both} !('undoes' in entry) || 'step' in entry`,
            "history.undo.entry.step": "!('undoes' in entry && 'step' in entry)",
            "history.redo.entry": "!('redoes' in entry) || 'step' in entry",
            "history.redo.entry.step": "!('redoes' in entry && 'step' in entry)",
        };
        expect(sent.filter((w) => w.startsWith("history.")).sort()).toEqual(
            Object.keys(kinds).sort(),
        );
        expect(h.RULES.split(ENTERS)).toHaveLength(2);
        for (const [entry, without] of Object.entries(kinds)) {
            const rules = h.RULES.replace(ENTERS, `${ENTERS} && (${without})`);
            const failures = await c.runCompat(rules, ninth, { only: ENTRIES });
            const first = failures.filter((f) => f.includes(" as its actor: expected allowed"));
            expect(first.map((f) => f.split(" as its")[0]?.split(" ").at(-1))).toEqual([entry]);
        }
    },
    5 * h.SETUP_TIMEOUT,
);

// trace: M3-13.2
test(
    "compat-10 closes one's own log, and a rule that lets only others close it fails it",
    async () => {
        const tenth = ALL.filter((s) => s.shapeSet === "compat-10");
        const only = ["history.close.account"];
        expect(tenth.flatMap((s) => c.sentWrites(s))).toEqual(expect.arrayContaining(only));
        expect(await c.runCompat(h.RULES, tenth, { only })).toEqual([]);
        expect(h.RULES.split(CLOSES)).toHaveLength(2);
        const others = h.RULES.replace(
            CLOSES,
            CLOSES.replace("(resource.data.uid == request.auth.uid", "(false"),
        );
        const failures = await c.runCompat(others, tenth, { only });
        const forms = c.FORMS.filter((f) => f.groups.includes("history.close.account"));
        expect(failures.map((f) => f.split(": expected allowed")[0])).toEqual([
            "compat-10 history.close.account as its actor",
            ...forms.map((f) => `compat-10 history.close.account ${f.name}`),
        ]);
    },
    h.SETUP_TIMEOUT,
);

// trace: M3-13.4
test(
    "compat-11 closes another person's log, and a rule that lets everyone close only their own fails it alone",
    async () => {
        const eleventh = ALL.filter((s) => s.shapeSet === "compat-11");
        const only = ["history.close.account", "history.close.former"];
        expect(eleventh.flatMap((s) => c.sentWrites(s))).toEqual(expect.arrayContaining(only));
        expect(await c.runCompat(h.RULES, eleventh, { only })).toEqual([]);
        expect(h.RULES.split(CLOSES_FORMER)).toHaveLength(2);
        const own = h.RULES.replace(CLOSES_FORMER, "return false;");
        const failures = await c.runCompat(own, eleventh, { only });
        const forms = c.FORMS.filter((f) => f.groups.includes("history.close.former"));
        expect(failures.map((f) => f.split(": expected allowed")[0])).toEqual([
            "compat-11 history.close.former as its actor",
            ...forms.map((f) => `compat-11 history.close.former ${f.name}`),
        ]);
    },
    h.SETUP_TIMEOUT,
);

// trace: M3-15.3.1
// The runner's own test of the maps in an entry: an edit of compat-1 with one, and a rule that asks for its maps alone in
// place of the entry's: a name and a year in `before`, and in `after` all that the edit changed.
describe("a field inside a map", () => {
    const create = "allow create: if signedIn() && createsEntry(lid, log, cid);";
    const item = "(itemDoc(lid, 'item0000000000000001')).data";
    const rules = h.RULES.replace(
        create,
        () => `function holds(before, after, was, item) {
            return validFields(before, false) && before.keys().hasAll(['name', 'releaseYear'])
              && validFields(after, false) && item.diff(after).unchangedKeys().hasAll(after.keys())
              && after.keys().toSet().hasAll(item.diff(was).affectedKeys().difference(['updatedAt', 'updatedBy'].toSet()));
          }
          allow create: if signedIn() && followsList(get(listDoc(lid)).data)
            && holds(request.resource.data.before, request.resource.data.after, get${item}, getAfter${item});`,
    );
    const FIELDS = {
        ...{ "before/name": "string", "before/releaseYear": "int" },
        ...{ "after/name": "string", "after/releaseYear": "int", "after/reReleaseYear": "int" },
    };
    const run = (fields: Record<string, string>): Promise<string[]> => {
        const edits = FIRST.flatMap((s) => s.writes).filter((w) => w.batch === "item.edit");
        const path = "lists/{listId}/history/{logId}/changes/{entryId}";
        const entry = edits.map((w) => ({
            ...{ ...w, id: "item.edit.entry", method: "set" as const, path, fields },
        }));
        const set: c.ShapeSet = { shapeSet: "compat-99", writes: [...edits, ...entry] };
        return c.runCompat(rules, [set], { only: ["item.edit"] });
    };
    const forms = c.FORMS.filter((f) => f.groups.includes("item.edit")).map((f) => f.name);

    test(
        "is sent in its map, in every form of the edit, and after holds what the item then does",
        async () => {
            expect(h.RULES.split(create)).toHaveLength(2);
            expect(await run(FIELDS)).toEqual([]);
        },
        h.SETUP_TIMEOUT,
    );

    const without = (field: string): Record<string, string> =>
        Object.fromEntries(Object.entries(FIELDS).filter(([f]) => f !== field));
    test.each([
        ["of another type", { ...FIELDS, "before/releaseYear": "string" }, []],
        ["missing in before", without("before/releaseYear"), []],
        ["missing in after", without("after/name"), ["of a year alone"]],
    ])(
        "%s is denied in each form that changes it",
        async (_what, fields, unchanged: string[]) => {
            const rows = ["as its actor", ...forms.filter((f) => !unchanged.includes(f))];
            const failures = await run(fields);
            expect(failures.map((f) => f.split(": expected allowed")[0])).toEqual(
                rows.map((row) => `compat-99 item.edit + item.edit.entry ${row}`),
            );
        },
        h.SETUP_TIMEOUT,
    );
});

// trace: M2-150
// One rule narrowed for one other form an installed app sends a write in (#1210): the rows of that form fail, each
// naming the write and the form, and no other row does, so the write's first form alone would not show it.
const PLAIN = "on a PLAIN list";
const PRIVATE = "by the creator on a private list";
const MEMBER = "by a member, not the creator";
const LEFT = "by its creator, once the household is deleted and cleaned up";
const ORPHANED = "by the creator, once the household is deleted";
const OWNER = "by the owner";
const FOLLOWS = "return list.createdBy == request.auth.uid || inLiveHousehold(list.sharedWith);";
const ADDER = `|| uid == list.createdBy
        || (uid is string && list.sharedWith is string
          && exists(memberDoc(list.sharedWith, uid)))`;
const GONE = "of a doc already gone";
const HANDED = "by an owner who did not create the household";
const EMPTIED = "of a household that no longer names its creator";
const FOUNDERS = "of the member doc of a creator who handed the household over";
const NO_INVITE = "of a household that made no invite";
const LIMIT = "with a name at the limit";
const SHORT = "with a name of one code point";
const ADDS = ["item.create", "item.create.had"];
const USER_NAMES = ["user.saveName", "user.create", "user.rename", "household.create"];
const COUNTED = ["invite.create.counted"];
const MADE = [...ADDS, "item.undo"];
const YEARED = [...ADDS, "item.edit"];
const ITEM_NAMES = [...MADE, "item.edit", "item.edit.clearYear"];
const ORDERED = "on a list in My order";
const NULLED = ["item.anonymise.account", "item.anonymise.former"];
const YEARS = "['releaseYear', 'reReleaseYear']";
const MOVES = ["order.move", "order.move.several", "order.move.takeOut", "order.move.back"];
const ORDERS = ["order.start", "list.sort", ...MOVES];
const UNDOABLE = [
    ...["history.add", "history.edit", "history.clearYear", "history.tick", "history.remove"],
];
const ENTRIES = [...UNDOABLE, "history.restore", "history.undo", "history.redo"];
const CLEAR = "history.clearYear";
const BASED = ENTRIES.filter((g) => g !== "history.remove");
const HISTORY_SHARE = "&& after.historyFrom == request.time && after.historyPrivate == true";
const SHARED_HOME = "get(householdDoc(after.sharedWith)).data";
const HISTORY_CLEARED = "&& after.historyCleared == true";
const HISTORY_DELETE = "(resource == null || resource.data[time] >= historyStart(list))";
const ENTRY_DELETE = "allow delete: if signedIn() && deletesHistory(get(listDoc(lid)).data, 'at');";
const LIST_CLEARED = "|| resource.data.get('historyCleared', false) == true)";
const BEFORE_SHARE = "by the creator, from before the share";
const START = "&& after.historyFrom == request.time && followsList(before)";
const LOG = "&& !deleting(list) && 'historyFrom' in list && followsList(list);";
const CLOSES = `&& closesLog(resource.data, request.resource.data)
          && (resource.data.uid == request.auth.uid`;
const CLOSES_FORMER = "return formerUid(uid, list) && followsList(list);";
const ENTERS = "return takesEntries(get(logDoc(lid, log)).data, list)";
const NAMES = ["history.add", "history.edit", "history.tick", "history.remove"];
const DATED = ["history.add", "history.edit", "history.remove"];
const EDITS = ["history.edit", CLEAR];
const BACK = "history.restore";
const GONE_OR_BACK = [BACK, "history.remove"];
const ITEM_AFTER = "getAfter(itemDoc(lid, entry.item)).data";
const WHOLE = "(entry.after == null ? entry.before : entry.after)";
const BEFORE_BOTH = "with the step to the value before both";
const BACKS = ["history.undo", BACK];
const NAMES_ONE = "entry.keys().hasAny(['undoes', 'redoes'])";
const NAMED_DATA = "get(entryDoc(lid, log, entry.get('undoes', entry.get('redoes', '-')))).data";
type Narrowed = [string, string, string, string, string[]];
const onEntry = (form: string, to: string, only: string, groups: string[]): Narrowed => {
    return [form, `${to}, on an entry`, ENTERS, `${ENTERS} && ${only}`, groups];
};
// What an Undo or Redo names, with each step, as the random histories of NamedStepRandomTest have them.
const NAMING: [string, string, string, string[]][] = [
    ["of a change that was undone", "'-', 'other'", "undoes", ["history.undo"]],
    ["of a change that was redone", "'-', 'other'", "redoes", ["history.redo", ...BACKS]],
    ["of a late Undo", "'late'", "undoes", [...BACKS, ...EDITS]],
    ["of a late Redo", "'late'", "redoes", BACKS],
    [BEFORE_BOTH, "'before'", "undoes", ["history.undo", "history.redo", ...EDITS]],
    [`${BEFORE_BOTH}, of a Redo`, "'before'", "redoes", ["history.undo"]],
];
const NARROWED: Narrowed[] = [
    [
        "a PLAIN list, the default kind",
        "to COLLECTION lists",
        "list.kind in ['PLAIN', 'COLLECTION']",
        "list.kind in ['COLLECTION']",
        ["list.create"],
    ],
    [
        PLAIN,
        "to COLLECTION lists, on the list's own updates",
        "allow update: if signedIn() && updatesList(lid);",
        "allow update: if signedIn() && resource.data.kind == 'COLLECTION' && updatesList(lid);",
        ["list.rename", "list.share", "list.stopSharing", "list.unshare", "list.flagDeleting"],
    ],
    [
        PLAIN,
        "to COLLECTION lists, on items and the delete",
        FOLLOWS,
        FOLLOWS.replace("return ", "return list.kind == 'COLLECTION' && (").replace(";", ");"),
        [
            ...["list.delete.items", "list.delete", "item.undo", "item.tick", "item.delete"],
            ...["item.anonymise.account", "item.anonymise.former"],
            ...["item.create", "item.create.had", "item.edit"],
        ],
    ],
    [
        "on a list with a countedItem",
        "to lists that never counted an item",
        "allow update: if signedIn() && updatesList(lid);",
        "allow update: if signedIn() && !('countedItem' in resource.data) && updatesList(lid);",
        [
            ...["list.rename", "list.share", "list.stopSharing", "list.unshare"],
            ...["list.flagDeleting", "item.undo", "item.tick", "item.delete"],
        ],
    ],
    [
        "before the email is verified",
        "to verified users, on create",
        "allow create: if isCaller(uid)",
        "allow create: if signedIn() && isCaller(uid)",
        ["user.create"],
    ],
    [
        "before the email is verified",
        "to verified users, on update",
        "allow update: if isCaller(uid)",
        "allow update: if signedIn() && isCaller(uid)",
        ["user.saveName"],
    ],
    [
        PRIVATE,
        "to shared lists, on rename",
        "&& (before.createdBy == request.auth.uid || inLiveHousehold(before.sharedWith)))",
        "&& before.sharedWith is string && (before.createdBy == request.auth.uid || inLiveHousehold(before.sharedWith)))",
        ["list.rename"],
    ],
    [
        PRIVATE,
        "to shared lists, on items and deletes",
        FOLLOWS,
        FOLLOWS.replace("return ", "return list.sharedWith is string && (").replace(";", ");"),
        [
            ...["list.flagDeleting", "list.delete.items", "list.delete"],
            ...["item.create", "item.create.had", "item.undo", "item.edit", "item.edit.clearYear"],
            ...["item.tick", "item.delete", "item.anonymise.former"],
        ],
    ],
    [
        MEMBER,
        "to the creator, on rename",
        "&& (before.createdBy == request.auth.uid || inLiveHousehold(before.sharedWith)))",
        "&& before.createdBy == request.auth.uid)",
        ["list.rename"],
    ],
    [
        MEMBER,
        "to the creator, on the deleting flag",
        "after.deleting == true\n            && followsList(before)",
        "after.deleting == true\n            && before.createdBy == request.auth.uid",
        ["list.flagDeleting"],
    ],
    [
        MEMBER,
        "to the creator, on the items of a list being deleted",
        "return (deleting(list)\n",
        "return ((deleting(list) && list.createdBy == request.auth.uid)\n",
        ["list.delete.items"],
    ],
    [
        MEMBER,
        "to the creator, on the list delete",
        "&& followsList(resource.data);",
        `&& (resource.data.createdBy == request.auth.uid
          || ('historyCleared' in resource.data && followsList(resource.data)));`,
        ["list.delete"],
    ],
    [
        MEMBER,
        "to the creator, on nulling the own uid in a COLLECTION list",
        "(before == request.auth.uid && after == null)",
        `(before == request.auth.uid && after == null
          && (list.createdBy == request.auth.uid || list.kind == 'PLAIN'))`,
        ["item.anonymise.account"],
    ],
    [
        "of an item the list's creator added",
        "to the creator's Undo of others",
        ADDER,
        "|| (list.createdBy == request.auth.uid && exists(memberDoc(list.sharedWith, uid)))",
        ["item.undo"],
    ],
    [
        "of an item another member added",
        "to the creator as the other adder",
        ADDER,
        "|| uid == list.createdBy",
        ["item.undo"],
    ],
    [
        "an untick",
        "to ticks",
        "return counts(iid, list, after, 0, item.have ? 1 : -1)",
        "return item.have && counts(iid, list, after, 0, 1)",
        ["item.tick"],
    ],
    [
        "after a full window has ended",
        "to a household's first window, or after one invite",
        `(!('inviteWindow' in before)
              || request.time >= before.inviteWindow + duration.value(1, 'd'))`,
        "(!('inviteWindow' in before) || before.invitesInWindow == 1)",
        ["invite.create.window"],
    ],
    [
        "over a leftover marker",
        "to a marker's create",
        "allow update: if signedIn()\n          && writesMarker(",
        "allow update: if false\n          && writesMarker(",
        ["member.remove"],
    ],
    [
        "by the owner, of a removed member's list",
        "to an owner who did not create the household",
        "before.createdBy is string && unsharesRemoved(before)",
        `before.createdBy is string && unsharesRemoved(before)
            && (deleting(before) || get(householdDoc(before.sharedWith)).data.createdBy != request.auth.uid)`,
        ["list.unshare"],
    ],
    [
        LEFT,
        "to a live household's lists",
        "&& (after.sharedWith == null\n",
        "&& ((after.sharedWith == null && get(householdDoc(before.sharedWith)).data.deleted == false)\n",
        ["list.unshare"],
    ],
    [
        "by its creator, removed from the household",
        "to the household's members, or under a tombstone",
        "&& (after.sharedWith == null\n",
        `&& ((after.sharedWith == null && (exists(memberDoc(before.sharedWith, request.auth.uid))
              || get(householdDoc(before.sharedWith)).data.deleted == true))\n`,
        ["list.unshare"],
    ],
    [
        "under a tombstone",
        "to a live household's users docs",
        "&& !existsAfter(memberDoc(before, request.auth.uid)));",
        "&& !existsAfter(memberDoc(before, request.auth.uid)) && get(householdDoc(before)).data.deleted == false);",
        ["user.clearHousehold"],
    ],
    [
        "of a doc already gone",
        "to a users doc that exists",
        "(resource == null || resource.data.householdId == null)",
        "resource.data.householdId == null",
        ["user.delete"],
    ],
    [
        "by a member, not the owner",
        "to the household's owner",
        "(before.sharedWith == null && inLiveHousehold(after.sharedWith))",
        `(before.sharedWith == null && inLiveHousehold(after.sharedWith)
                && get(householdDoc(after.sharedWith)).data.ownerUid == request.auth.uid)`,
        ["list.share"],
    ],
    [
        LEFT,
        "to a live household's invites, or expired ones",
        "|| leftover(invite, household)\n",
        "|| (leftover(invite, household) && invite.expiresAt < request.time)\n",
        ["invite.revoke"],
    ],
    [
        "by a member, not the owner",
        "to the member docs of the household's owner and creator",
        "(uid == request.auth.uid && changed.hasOnly(['displayName'])",
        "(uid in [household.ownerUid, household.createdBy] && uid == request.auth.uid && changed.hasOnly(['displayName'])",
        ["user.rename"],
    ],
    [
        OWNER,
        "to plain members, on create",
        "return code.matches(",
        "return household.ownerUid != request.auth.uid && code.matches(",
        ["invite.create.window", "invite.create.counted"],
    ],
    [
        OWNER,
        "to the invite's creator",
        "|| (household.ownerUid == request.auth.uid && household.deleted == false)\n",
        "\n",
        ["invite.revoke"],
    ],
    // trace: M2-182
    // The rarer forms, and those with fewer or more fields than the fixture (#1281).
    [
        GONE,
        "to items that exist, on a list being deleted",
        "return (deleting(list)\n",
        "return ((deleting(list) && resource != null)\n",
        ["list.delete.items"],
    ],
    [
        GONE,
        "to markers that exist",
        "allow get, list, delete: if signedIn() && managesMarkers(hid);",
        "allow get, list, delete: if signedIn() && resource != null && managesMarkers(hid);",
        ["household.cleanup.removed", "household.selfHeal.markers", "member.remove.markerDelete"],
    ],
    [
        GONE,
        "to member docs that exist",
        "allow delete: if signedIn() && deletesMember(hid, uid);",
        "allow delete: if signedIn() && resource != null && deletesMember(hid, uid);",
        ["household.cleanup.members", "household.selfHeal.member"],
    ],
    [
        EMPTIED,
        "to households that still name their creator",
        "&& exists(memberDoc(hid, after.ownerUid)) &&",
        "&& before.createdBy != null && exists(memberDoc(hid, after.ownerUid)) &&",
        ["household.transfer"],
    ],
    [
        HANDED,
        "to the household's creator, on the household",
        "&& ((before.ownerUid == request.auth.uid\n",
        "&& ((before.ownerUid == request.auth.uid && (before.createdBy == null || before.createdBy == request.auth.uid)\n",
        ["household.transfer", "household.delete"],
    ],
    [
        HANDED,
        "to the household's creator, on a marker's write",
        "ownerUid == request.auth.uid\n        && keys",
        "ownerUid == request.auth.uid && household.createdBy == request.auth.uid\n        && keys",
        ["member.remove"],
    ],
    [
        HANDED,
        "to the household's creator, on a marker's delete",
        "return (household.deleted == false && household.ownerUid == request.auth.uid)\n",
        "return (household.deleted == false && household.createdBy == request.auth.uid)\n",
        ["member.remove.markerDelete"],
    ],
    [
        HANDED,
        "to the household's creator, on the unshare of a removed member's list",
        "ownerUid == request.auth.uid\n        && !existsAfter",
        "createdBy == request.auth.uid\n        && !existsAfter",
        ["list.unshare"],
    ],
    [
        "with no years, on a COLLECTION list",
        "to items with a year there",
        "(!('releaseYear' in item)\n",
        "((!('releaseYear' in item) && (list.kind == 'PLAIN' || 'reReleaseYear' in item))\n",
        ["item.create", "item.create.had", "item.edit"],
    ],
    [
        "with a release year alone",
        "to both years or none",
        "&& item.createdAt is timestamp",
        "&& (!('releaseYear' in item) || 'reReleaseYear' in item) && item.createdAt is timestamp",
        ["item.create", "item.create.had"],
    ],
    [
        "with a re-release year alone",
        "to items with a release year",
        "&& item.createdAt is timestamp",
        "&& (!('reReleaseYear' in item) || 'releaseYear' in item) && item.createdAt is timestamp",
        ["item.create", "item.create.had"],
    ],
    [
        "of the re-release year, cleared",
        "to edits that keep it",
        "((!flips && writesItemTo(",
        "((!flips && ('reReleaseYear' in item || !('reReleaseYear' in resource.data)) && writesItemTo(",
        ["item.edit.clearYear"],
    ],
    [
        "of the adder alone",
        "to writes that null the last editor",
        "(changed.hasOnly(['createdBy', 'updatedBy'])\n",
        "(changed.hasOnly(['createdBy', 'updatedBy']) && changed.hasAny(['updatedBy'])\n",
        ["item.anonymise.account", "item.anonymise.former"],
    ],
    [
        "of the last editor alone",
        "to writes that leave no adder",
        "(changed.hasOnly(['createdBy', 'updatedBy'])\n",
        "(changed.hasOnly(['createdBy', 'updatedBy']) && item.createdBy == null\n",
        ["item.anonymise.account", "item.anonymise.former"],
    ],
    [
        "of the last editor, the adder gone",
        "to items whose other uid is not null yet",
        "return after == before || (before == request.auth.uid",
        "return (after == before && before is string) || (before == request.auth.uid",
        ["item.anonymise.account", "item.anonymise.former"],
    ],
    [
        "of the name alone",
        "to edits that change a year, where there is one",
        "((!flips && writesItemTo(",
        `((!flips && (!('releaseYear' in item) || changed.hasAny(${YEARS})) && writesItemTo(`,
        ["item.edit"],
    ],
    [
        "of a year alone",
        "to edits that change the name",
        "((!flips && writesItemTo(",
        "((!flips && changed.hasAny(['name']) && writesItemTo(",
        ["item.edit", "item.edit.clearYear"],
    ],
    [
        "with an item not had",
        "to items that are had, on the delete",
        "resource.data.have == true ? -1 : 0",
        "-1",
        ["item.delete"],
    ],
    [
        "with an item not had",
        "to items that are had, on the create",
        "after, 1, item.have ? 1 : 0)",
        "after, 1, 1)",
        ["item.undo"],
    ],
    [
        "with the deleted item's years",
        "to items without years, on the create",
        "&& item.createdAt is timestamp",
        `&& !item.keys().hasAny(${YEARS}) && item.createdAt is timestamp`,
        ["item.undo"],
    ],
    [
        "after a window of one invite has ended",
        "to windows that change the count",
        "(changed.hasOnly(['inviteWindow', 'invitesInWindow', 'countedInvite'])\n",
        "(changed.hasOnly(['inviteWindow', 'invitesInWindow', 'countedInvite']) && changed.hasAll(['invitesInWindow'])\n",
        ["invite.create.window"],
    ],
    [
        "by the household's creator, who handed it over",
        "to members who did not create the household",
        "household.ownerUid != request.auth.uid)",
        "household.ownerUid != request.auth.uid && household.createdBy != request.auth.uid)",
        ["household.leave"],
    ],
    [
        "with an invite a member made",
        "to the owner's invites",
        "&& exists(memberDoc(hid, invite.createdBy))",
        "&& invite.createdBy == get(householdDoc(hid)).data.ownerUid",
        ["household.join"],
    ],
    [
        "over a leftover marker",
        "to people without a marker",
        "&& exists(memberDoc(hid, invite.createdBy))",
        "&& exists(memberDoc(hid, invite.createdBy)) && !exists(markerDoc(hid, request.auth.uid))",
        ["household.join"],
    ],
    [
        "with no adder left",
        "to items with an adder, on the update",
        "&& validItem(item)\n        && ((!flips",
        "&& validItem(item) && resource.data.createdBy is string\n        && ((!flips",
        ["item.edit", "item.edit.clearYear", "item.tick"],
    ],
    [
        "with no adder left",
        "to items with an adder, on the delete",
        "return (deleting(list)\n          || counts(",
        "return (deleting(list)\n          || resource.data.createdBy is string && counts(",
        ["item.delete"],
    ],
    [
        NO_INVITE,
        "to households that made an invite, on the delete",
        "&& ((after.deleted == true && after.name == ''",
        "&& ((after.deleted == true && 'countedInvite' in before && after.name == ''",
        ["household.delete"],
    ],
    [
        NO_INVITE,
        "to households that made an invite, on the cleanup",
        "household.deleted == true && household.ownerUid == request.auth.uid;",
        "household.deleted == true && household.ownerUid == request.auth.uid && 'countedInvite' in household;",
        ["household.cleanup.removed", "household.cleanup.members", "household.selfHeal.markers"],
    ],
    [
        NO_INVITE,
        "to households that made an invite, on a member doc",
        "&& ((uid == request.auth.uid && changed.hasOnly(['displayName'])",
        "&& 'countedInvite' in household && ((uid == request.auth.uid && changed.hasOnly(['displayName'])",
        ["user.rename"],
    ],
    [
        NO_INVITE,
        "to households that made an invite, on a share",
        "(before.sharedWith == null && inLiveHousehold(after.sharedWith))",
        "(before.sharedWith == null && inLiveHousehold(after.sharedWith) && 'countedInvite' in get(householdDoc(after.sharedWith)).data)",
        ["list.share"],
    ],
    [
        "by someone without a household",
        "to users docs with a household, where it does not change",
        "return after == before\n        || (before == null",
        "return (after == before && before is string)\n        || (before == null",
        ["user.saveName", "user.pin", "user.unpin", "user.archive", "user.unarchive"],
    ],
    [
        FOUNDERS,
        "to member docs with viaInvite, on a delete",
        "allow delete: if signedIn() && deletesMember(hid, uid);",
        "allow delete: if signedIn() && (resource == null || 'viaInvite' in resource.data) && deletesMember(hid, uid);",
        ["household.cleanup.members", "household.selfHeal.member"],
    ],
    [
        FOUNDERS,
        "to the owner and members with viaInvite",
        "(uid == request.auth.uid && changed.hasOnly(['displayName'])",
        "((uid == household.ownerUid || 'viaInvite' in doc) && uid == request.auth.uid && changed.hasOnly(['displayName'])",
        ["user.rename"],
    ],
    [
        "by someone without a saved name",
        "to users docs with a name, unless they have a household",
        "return request.auth != null && request.auth.uid == uid;",
        "return request.auth.uid == uid && (resource == null || resource.data.householdId != null || 'name' in resource.data);",
        ["user.delete", "household.create", "household.join"],
    ],
    [
        "of an expired invite",
        "to open invites, for the household's members",
        "allow delete: if signedIn() && deletesInvite(code);",
        `allow delete: if signedIn() && (resource.data.expiresAt > request.time
          || !exists(memberDoc(resource.data.householdId, request.auth.uid))) && deletesInvite(code);`,
        ["invite.revoke", "household.leave", "member.remove", "household.cleanup.invites"],
    ],
    [
        "of an expired invite, once the household is deleted and cleaned up",
        "to a deleted household's open invites",
        "return household.deleted == true && invite.createdBy == request.auth.uid;",
        "return household.deleted == true && invite.createdBy == request.auth.uid && invite.expiresAt > request.time;",
        ["invite.revoke"],
    ],
    // trace: M2-215
    [
        "with a re-release year before the release year",
        "to re-releases from the release year on",
        "validYear(item.reReleaseYear))",
        "validYear(item.reReleaseYear) && item.reReleaseYear >= item.get('releaseYear', 0))",
        YEARED,
    ],
    [
        "of a list being deleted",
        "to lists that are not, on the creator's",
        "&& (after.sharedWith == null\n",
        "&& ((after.sharedWith == null && !deleting(before))\n",
        ["list.unshare"],
    ],
    [
        "by the owner, of a removed member's list being deleted",
        "to lists that are not",
        "return household.deleted == false && household.ownerUid == request.auth.uid\n        && !existsAfter",
        "return !deleting(list) && household.deleted == false && household.ownerUid == request.auth.uid\n        && !existsAfter",
        ["list.unshare"],
    ],
    [
        ORPHANED,
        "to the live household's members, on rename",
        "&& (before.createdBy == request.auth.uid || inLiveHousehold(before.sharedWith)))",
        "&& (before.sharedWith == null ? before.createdBy == request.auth.uid : inLiveHousehold(before.sharedWith)))",
        ["list.rename"],
    ],
    [
        ORPHANED,
        "to the live household's members, on items and deletes",
        FOLLOWS,
        "return list.sharedWith == null ? list.createdBy == request.auth.uid : inLiveHousehold(list.sharedWith);",
        [
            ...["list.flagDeleting", "list.delete.items", "list.delete"],
            ...["item.create", "item.create.had", "item.undo", "item.edit", "item.edit.clearYear"],
            ...["item.tick", "item.delete", "item.anonymise.former"],
        ],
    ],
    // trace: M2-182
    // At each limit the app allows, a rule narrower by one (#1282).
    [LIMIT, "to names of 49 code points", "{1,50}", "{1,49}", [...USER_NAMES, "household.join"]],
    [LIMIT, "to list names of 79", "{1,80}", "{1,79}", ["list.create", "list.rename"]],
    [LIMIT, "to item names of 199", "{1,200}", "{1,199}", ITEM_NAMES],
    [SHORT, "to names of 2 or more", "{1,50}", "{2,50}", [...USER_NAMES, "household.join"]],
    [SHORT, "to list names of 2 or more", "{1,80}", "{2,80}", ["list.create", "list.rename"]],
    [SHORT, "to item names of 2 or more", "{1,200}", "{2,200}", ITEM_NAMES],
    ["as the last of its window", "to 19 invites", "Window <= 20", "Window <= 19", COUNTED],
    ["as the last item of a full list", "to 1,999 items", "Count <= 2000", "Count <= 1999", MADE],
    [
        "on a full list",
        "to lists with room",
        "return after.countedItem == iid",
        "return list.itemCount < 2000 && after.countedItem == iid",
        ["item.tick", "item.delete"],
    ],
    ["with the first year", "to years from 1901", "year >= 1900", "year >= 1901", YEARED],
    ["with the last year", "to 49 years ahead", "year() + 50", "year() + 49", YEARED],
    // trace: M2-197.1.2
    [
        "onto 499 pins, the last the limit allows",
        "to 499 pins",
        "ids.size() <= 500",
        "ids.size() <= 499",
        ["user.pin"],
    ],
    // trace: M2-199.1.2.1
    [
        "onto 499 archived lists, the last the limit allows",
        "to 499 archived lists",
        "ids.size() <= 500",
        "ids.size() <= 499",
        ["user.archive"],
    ],
    [
        "of a pinned list",
        "to writes that leave the pins alone",
        "&& householdIdChange(resource.data.householdId, request.resource.data.householdId);",
        "&& householdIdChange(resource.data.householdId, request.resource.data.householdId)\n        && (!('pinned' in resource.data) || request.resource.data.pinned == resource.data.pinned);",
        ["user.archive", "user.unarchive"],
    ],
    [
        "of someone with archived lists",
        "to users docs without archived lists",
        "return request.auth != null && request.auth.uid == uid;",
        "return request.auth != null && request.auth.uid == uid && (resource == null || !('archived' in resource.data));",
        [
            ...["user.saveName", "user.rename", "user.clearHousehold", "user.delete"],
            ...["user.pin", "user.unpin"],
            ...["household.create", "household.join", "household.leave"],
        ],
    ],
    [
        "of someone with pins",
        "to users docs without pins",
        "return request.auth != null && request.auth.uid == uid;",
        "return request.auth != null && request.auth.uid == uid && (resource == null || !('pinned' in resource.data));",
        [
            ...["user.saveName", "user.rename", "user.clearHousehold", "user.delete"],
            ...["household.create", "household.join", "household.leave"],
        ],
    ],
    // trace: M2-270.3 ITEM-08.6
    // K15: the writes of an app that knows no order, on a list someone put in My order.
    [
        ORDERED,
        "to lists without sort, on the list's own updates",
        "allow update: if signedIn() && updatesList(lid);",
        "allow update: if signedIn() && !('sort' in resource.data) && updatesList(lid);",
        ["list.rename", "list.share", "list.stopSharing", "list.unshare", "list.flagDeleting"],
    ],
    [
        ORDERED,
        "to lists without an order, on items",
        FOLLOWS,
        FOLLOWS.replace("return ", "return !('sort' in list) && (").replace(";", ");"),
        ["list.delete.items", ...ITEM_NAMES, "item.tick", "item.delete", ...NULLED],
    ],
    // The delete leaves the order document behind (accepted, K15), so a rule may not ask for it to go too.
    [
        ORDERED,
        "to lists whose order goes with them, on the delete",
        "allow delete: if signedIn() && deletesList();",
        "allow delete: if signedIn() && !existsAfter(orderDoc(lid)) && deletesList();",
        ["list.delete"],
    ],
    // trace: M3-12
    // The share of a list with a history (compat-7), in the forms of any share and in the one only it has.
    ...(
        [
            [PLAIN, "to COLLECTION lists", "before.kind == 'COLLECTION'"],
            [
                "on a list with a countedItem",
                "to lists that never counted an item",
                "!('countedItem' in before)",
            ],
            [
                "by a member, not the owner",
                "to the household's owner",
                `${SHARED_HOME}.ownerUid == request.auth.uid`,
            ],
            [NO_INVITE, "to households that made an invite", `'countedInvite' in ${SHARED_HOME}`],
            [ORDERED, "to lists without sort", "!('sort' in before)"],
            ["again, after a stop sharing", "to a first share", "!('historyPrivate' in before)"],
        ] as const
    ).map(([form, to, only]): [string, string, string, string, string[]] => [
        form,
        `${to}, on a share with a history`,
        HISTORY_SHARE,
        `${HISTORY_SHARE} && ${only}`,
        ["list.share.history"],
    ]),
    // trace: M3-12.1
    // The deletes of a history (compat-8): `list` is the list in both rules.
    ...(
        [
            [PLAIN, "to COLLECTION lists", "list.kind == 'COLLECTION'"],
            [PRIVATE, "to shared lists", "list.sharedWith is string"],
            [
                MEMBER,
                "to the list's creator",
                "(list.createdBy == request.auth.uid || 'historyPrivate' in list)",
            ],
            [
                ORPHANED,
                "to lists of a live household",
                "(list.sharedWith == null || get(householdDoc(list.sharedWith)).data.deleted == false)",
            ],
            [ORDERED, "to lists without sort", "!('sort' in list)"],
            [
                BEFORE_SHARE,
                "to lists shared without one",
                "(!('historyPrivate' in list) || list.createdBy != request.auth.uid)",
            ],
        ] as const
    ).flatMap(([form, to, only]): [string, string, string, string, string[]][] => [
        [
            form,
            `${to}, on the deletes of a history`,
            HISTORY_DELETE,
            `${HISTORY_DELETE} && ${only}`,
            ["list.delete.history"],
        ],
        [
            form,
            `${to}, on the end of a history`,
            HISTORY_CLEARED,
            `${HISTORY_CLEARED} && ${only.replaceAll("list.", "before.").replace("in list", "in before")}`,
            ["list.clearHistory"],
        ],
    ]),
    [
        "on a list with a countedItem",
        "to lists that never counted an item, on the end of a history",
        HISTORY_CLEARED,
        `${HISTORY_CLEARED} && !('countedItem' in before)`,
        ["list.clearHistory"],
    ],
    [
        "by a member, since the share",
        "to the creator, where a history was shared",
        HISTORY_DELETE,
        `${HISTORY_DELETE} && (list.createdBy == request.auth.uid || !('historyPrivate' in list))`,
        ["list.delete.history"],
    ],
    [
        "of entries alone, before the last page",
        "to a log's last entries, with its document",
        ENTRY_DELETE,
        ENTRY_DELETE.replace(";", " && !existsAfter(logDoc(lid, log));"),
        ["list.delete.history"],
    ],
    [
        GONE,
        "to logs and entries that exist",
        HISTORY_DELETE,
        "resource.data[time] >= historyStart(list)",
        ["list.delete.history"],
    ],
    [
        "of a closed log",
        "to open logs",
        HISTORY_DELETE,
        `${HISTORY_DELETE} && (resource == null || !('until' in resource.data))`,
        ["list.delete.history"],
    ],
    [
        "by the creator, once its history is gone",
        "to lists shared without one, on the delete",
        LIST_CLEARED,
        LIST_CLEARED.replace("true)", "true && !('historyPrivate' in resource.data))"),
        ["list.delete"],
    ],
    [
        "by a member, once its history is gone",
        "to the creator, on the delete of a list that had one",
        LIST_CLEARED,
        LIST_CLEARED.replace("true)", "true && resource.data.createdBy == request.auth.uid)"),
        ["list.delete"],
    ],
    // trace: M3-13.2
    // The close of one's own log (compat-10), which asks nothing of the list. Each of these rules lets the list's creator
    // through, who never sends it: a row sent as the creator would not fail.
    ...(
        [
            [PLAIN, "to COLLECTION lists", "LIST.kind == 'COLLECTION'"],
            [
                "on a list with a countedItem",
                "to lists that never counted an item",
                "!('countedItem' in LIST)",
            ],
            [
                "in a log from before the share",
                "to logs since the share",
                "resource.data.since >= LIST.historyFrom",
            ],
            ["on a list that is being deleted", "to lists that stay", "deleting(LIST) == false"],
            [
                "on a list no longer shared",
                "to who still sees the list",
                "inLiveHousehold(LIST.sharedWith)",
            ],
            [ORDERED, "to lists without sort", "!('sort' in LIST)"],
        ] as const
    ).map(([form, to, only]): Narrowed => [
        form,
        `${to}, on the close of a log`,
        CLOSES,
        `${CLOSES} && (LIST.createdBy == request.auth.uid || ${only})`.replaceAll(
            "LIST",
            "get(listDoc(lid)).data",
        ),
        ["history.close.account"],
    ]),
    // trace: M3-13.4
    // The close of another person's log (compat-11), by who follows the list once its writer does not.
    ...(
        [
            [PLAIN, "to COLLECTION lists", "list.kind == 'COLLECTION'"],
            [
                "on a list with a countedItem",
                "to lists that never counted an item",
                "!('countedItem' in list)",
            ],
            [PRIVATE, "to shared lists", "list.sharedWith is string"],
            [
                "by the list's creator",
                "to members, where the list is shared with a live household",
                `(list.sharedWith == null || list.createdBy != request.auth.uid
                  || get(householdDoc(list.sharedWith)).data.deleted)`,
            ],
            [
                ORPHANED,
                "to lists of a live household",
                "(list.sharedWith == null || get(householdDoc(list.sharedWith)).data.deleted == false)",
            ],
            [
                "in a log from before the share",
                "to logs since the share",
                "resource.data.since >= list.historyFrom",
            ],
            [ORDERED, "to lists without sort", "!('sort' in list)"],
        ] as const
    ).map(([form, to, only]): Narrowed => [
        form,
        `${to}, on the close of another's log`,
        CLOSES_FORMER,
        CLOSES_FORMER.replace(";", ` && ${only};`),
        ["history.close.former"],
    ]),
    // trace: M3-15.3.2
    // trace: M3-15
    // The start of a history, a log and the entries (compat-9): `list` is the list before the batch in all three rules.
    ...(
        [
            [PLAIN, "to COLLECTION lists", "list.kind == 'COLLECTION'"],
            ["on a list with a countedItem", "to lists with none", "!('countedItem' in list)"],
            [PRIVATE, "to shared lists", "list.sharedWith is string"],
            [
                ORPHANED,
                "to lists of a live household",
                "(list.sharedWith == null || get(householdDoc(list.sharedWith)).data.deleted == false)",
            ],
            [ORDERED, "to lists without sort", "!('sort' in list)"],
        ] as const
    ).flatMap(([form, to, only]): Narrowed[] => [
        [
            form,
            `${to}, on the start of a history`,
            START,
            `${START} && ${only.replaceAll("list.", "before.").replace("in list", "in before")}`,
            ["history.start"],
        ],
        [form, `${to}, on a log`, LOG, LOG.replace(";", ` && ${only};`), ["history.log"]],
        // Nothing on a PLAIN list has a year to clear.
        onEntry(form, to, only, form === PLAIN ? ENTRIES.filter((g) => g !== CLEAR) : ENTRIES),
    ]),
    onEntry(
        "by the creator, in a log from before the share",
        "to logs since the last share",
        "get(logDoc(lid, log)).data.since >= list.historyFrom",
        ENTRIES,
    ),
    onEntry(
        "by a member, in a log since the share",
        "to the creator, where a history was shared",
        "(list.createdBy == request.auth.uid || !('historyPrivate' in list))",
        ENTRIES,
    ),
    onEntry(
        "with a name other than the item's",
        "to the item's own name, where it is one of letters",
        `(entry.name == ${ITEM_AFTER}.name || !entry.name.matches('[A-Za-z ]{2,}'))`,
        ["history.tick"],
    ),
    onEntry("an untick", "to ticks", "entry.after.have", ["history.tick"]),
    onEntry(
        "of a year alone",
        "to edits of the name or of a first year",
        "('name' in entry.after || entry.before.keys().size() == 0)",
        EDITS,
    ),
    onEntry(
        "of the name alone",
        "to edits that change a year, where there is one",
        `(list.kind == 'PLAIN' || !('name' in entry.after) || entry.before.keys().hasAny(${YEARS}))`,
        ["history.edit"],
    ),
    onEntry(
        "with no years, on a COLLECTION list",
        "to items with a year there",
        `(list.kind == 'PLAIN' || ${WHOLE}.keys().hasAny(${YEARS}))`,
        ["history.add", ...GONE_OR_BACK],
    ),
    // The rules' own names and years have a default of one letter and 1900, so these two look at the entry.
    onEntry(
        SHORT,
        "to item names of 2 or more",
        `${WHOLE}.get('name', entry.get('name', '--')).matches('.{2,}')`,
        NAMES,
    ),
    onEntry("with the first year", "to 1901 on", `${WHOLE}.get('releaseYear', 0) != 1900`, DATED),
    onEntry("with an item had", "to items not had", "entry.after.have == false", ["history.add"]),
    onEntry("with an item not had", "to items had", `${WHOLE}.have`, GONE_OR_BACK),
    onEntry(
        "as an Undo",
        "to changes and Redos",
        "('step' in entry || !('undoes' in entry))",
        UNDOABLE,
    ),
    onEntry("as a Redo", "to changes and Undos", "('step' in entry || !('redoes' in entry))", [
        ...[...UNDOABLE, BACK],
    ]),
    onEntry(
        "with the step to the other version",
        "to no such step",
        "entry.get('step', '-') != 'other'",
        [...EDITS, "history.tick", ...GONE_OR_BACK],
    ),
    ...NAMING.map(([form, steps, named, only]) =>
        onEntry(
            form,
            `to no ${named} in the entry it names, with the step ${steps}`,
            `!(entry.get('step', '-') in [${steps}] && ${NAMES_ONE} && '${named}' in ${NAMED_DATA})`,
            only,
        ),
    ),
    onEntry(
        `${BEFORE_BOTH}, of the change itself`,
        "to an Undo or Redo as the entry it names, with the step before",
        `(entry.get('step', '-') != 'before' || ${NAMED_DATA}.keys().hasAny(['undoes', 'redoes']))`,
        ["history.undo"],
    ),
    // As plain as an add's, till M3-17 names what an Undo undoes (M3-15.1).
    onEntry(
        "without the removal it undoes",
        "to a plain add of an item made now",
        "(entry.keys().hasAny(['undoes', 'redoes']) || entry.after.createdAt == request.time)",
        [BACK],
    ),
    onEntry(
        "of an own item that the server has",
        "to own items it has not",
        "(!('mine' in entry) || entry.before.createdAt == request.time)",
        ["history.remove"],
    ),
    onEntry(
        "of the release year, cleared",
        "to the re-release year with it",
        "('reReleaseYear' in entry.before || !('name' in entry.after))",
        [CLEAR],
    ),
    onEntry("of the re-release year, cleared", "to both", "'releaseYear' in entry.before", [CLEAR]),
    onEntry(
        "of a year the item did not have",
        "to years it had",
        "entry.before.keys().hasAll(entry.after.keys())",
        ["history.edit"],
    ),
    onEntry("with nothing seen from the server", "to a base", "entry.base != null", BASED),
    onEntry(
        "of an item the list's creator added",
        "to the creator's Undo of others",
        `(${ITEM_AFTER}.createdBy in [null, request.auth.uid] || list.createdBy == request.auth.uid)`,
        [BACK],
    ),
    onEntry(
        "of an item another member added",
        "to the creator as the other adder",
        `${ITEM_AFTER}.createdBy in [null, request.auth.uid, list.createdBy]`,
        [BACK],
    ),
    [
        "by a member, in a log since the share",
        "to lists that had no history when they were shared, on a log",
        LOG,
        LOG.replace(";", " && !('historyPrivate' in list);"),
        ["history.log"],
    ],
    [LIMIT, "to item names of 199, also in an entry", "{1,200}", "{1,199}", NAMES],
    [
        "with the last year",
        "to 49 years ahead, also in an entry",
        "year() + 50",
        "year() + 49",
        DATED,
    ],
    // trace: M2-270.6
    // The order's own writes (compat-4), in the forms of any write of a list and in those only they have.
    [
        PLAIN,
        "to COLLECTION lists, on the order",
        FOLLOWS,
        FOLLOWS.replace("return ", "return list.kind == 'COLLECTION' && (").replace(";", ");"),
        ORDERS,
    ],
    [
        "on a list with a countedItem",
        "to lists that never counted an item, on the order",
        FOLLOWS,
        FOLLOWS.replace("return ", "return !('countedItem' in list) && (").replace(";", ");"),
        ORDERS,
    ],
    [
        PRIVATE,
        "to shared lists, on the order",
        FOLLOWS,
        FOLLOWS.replace("return ", "return list.sharedWith is string && (").replace(";", ");"),
        ORDERS,
    ],
    [
        ORPHANED,
        "to the live household's members, on the order",
        FOLLOWS,
        "return list.sharedWith == null ? list.createdBy == request.auth.uid : inLiveHousehold(list.sharedWith);",
        ORDERS,
    ],
    [
        "of an empty list",
        "to lists with an item",
        "start.matches('([A-Za-z0-9]{20})*')",
        "start.matches('([A-Za-z0-9]{20})+')",
        ["order.start"],
    ],
    ["of a full list", "to 1,999 items", "size() <= 40000", "size() <= 39980", ["order.start"]],
    [
        "to today's order",
        "to My order",
        "after.sort in ['HAND', 'KIND']",
        "after.sort in ['HAND']",
        ["list.sort"],
    ],
    [
        "on a list back in today's order",
        "to lists in My order",
        "hasOnly(['placed']) &&",
        "hasOnly(['placed']) && list.sort == 'HAND' &&",
        MOVES,
    ],
    [
        "to places of 50 characters, the longest",
        "to 49",
        "'[0-9A-Za-z]{0,49}[1-9A-Za-z](,",
        "'[0-9A-Za-z]{0,48}[1-9A-Za-z](,",
        ["order.move"],
    ],
    [
        "as the last of 4,000 places",
        "to 3,999 places",
        "placed.size() <= 4000",
        "placed.size() <= 3999",
        ["order.move"],
    ],
];
// A later fixture's writes of the order itself are no older shape, so that fixture's groups of them are left out.
// trace: M2-270.3
const olderOnLists = (sets: c.ShapeSet[]): string[] => [
    ...new Set(
        sets.flatMap(({ writes }) => {
            const groupsOf = (only: (w: c.Write) => boolean): string[] =>
                writes.filter(only).map((w) => w.batch ?? w.id);
            const newer = groupsOf((w) => w.path.includes("/order/") || "sort" in w.fields);
            return groupsOf((w) => w.path.startsWith("lists/") && w.id !== "list.create").filter(
                (g) => !newer.includes(g),
            );
        }),
    ),
];
test("the writes on a list in My order are all of a list or its items that a fixture has, but its create", () => {
    const sets = c.setsFrom(ALL, FLOOR.shapeSet);
    const ordered = c.FORMS.filter((f) => f.name === ORDERED).flatMap((f) => f.groups);
    expect(ordered.sort()).toEqual(olderOnLists(sets).sort());
    // A later fixture whose list delete takes the order along, in one batch of the same name (M2.md K19).
    const deletes = FIRST.flatMap((s) => s.writes).filter((w) => w.id === "list.delete");
    const both = deletes.flatMap((w) => [w, { ...w, path: `${w.path}/order/hand` }]);
    const later: c.ShapeSet = { shapeSet: "compat-99", writes: both };
    expect(olderOnLists([later])).toEqual([]);
    expect(olderOnLists([...sets, later]).sort()).toEqual(ordered);
});

// An older version on a list with a history that a newer one started (M3.md H13), private or shared since. All its
// writes on the list and its items pass there as they do without one, but its share and its list delete, which know
// nothing of the history: a compat-1 build is below the floor before any list has one (M3-O6).
// trace: M3-10.1
const STARTED = { historyFrom: new Date(0) };
const HISTORIES = [
    ["never shared since", STARTED],
    ["shared since", { ...STARTED, historyPrivate: true }],
] as const;
const REFUSED = ["list.share", "list.delete"];
const ON_LISTS = olderOnLists(FIRST).filter((g) => !REFUSED.includes(g));
test.each(HISTORIES)(
    "on a list with a history, %s, every write of compat-1 on an item passes, and on the list all but two",
    async (_state, list) => {
        const items = "create create.had undo edit edit.clearYear tick delete";
        expect(ON_LISTS).toEqual(
            expect.arrayContaining([
                ...items.split(" ").map((write) => `item.${write}`),
                ...["item.anonymise.account", "item.anonymise.former", "list.delete.items"],
            ]),
        );
        expect(await c.runCompat(h.RULES, FIRST, { only: ON_LISTS, list })).toEqual([]);
    },
    2 * h.SETUP_TIMEOUT,
);

test.each(REFUSED.flatMap((group) => HISTORIES.map((state) => [group, ...state] as const)))(
    "%s of compat-1 is denied in every form on a list with a history, %s, and passes without one",
    async (group, _state, list) => {
        expect(await c.runCompat(h.RULES, FIRST, { only: [group] })).toEqual([]);
        const failures = await c.runCompat(h.RULES, FIRST, { only: [group], list });
        // Not a form of a list whose history has ended (historyCleared), as M3-12.1 adds one: its delete passes.
        const forms = c.FORMS.filter(
            (f) =>
                f.groups.includes(group) &&
                !Object.values(f.world ?? {}).some((doc) => doc?.historyCleared === true),
        );
        const rows = ["as its actor", ...forms.map((f) => f.name)];
        expect(failures.map((f) => f.split(": expected allowed")[0])).toEqual(
            rows.map((row) => `compat-1 ${group} ${row}`),
        );
        for (const f of failures) expect(f).toContain("PERMISSION_DENIED");
    },
    h.SETUP_TIMEOUT,
);

test(
    "a rule that refuses a tick on a list with a history fails the suite there, and only there",
    async () => {
        const needle = "return counts(iid, list, after, 0, item.have ? 1 : -1) && ";
        expect(h.RULES.split(needle)).toHaveLength(2);
        const rules = h.RULES.replace(needle, `${needle}!('historyFrom' in list) && `);
        const only = ["item.tick"];
        expect(await c.runCompat(rules, FIRST, { only })).toEqual([]);
        const failures = await c.runCompat(rules, FIRST, { only, list: STARTED });
        expect(failures[0]).toContain("compat-1 item.tick");
        expect(failures[0]).toContain("as its actor: expected allowed");
    },
    h.SETUP_TIMEOUT,
);

test("every form names groups, writes and fields that exist, and has a narrowed rule for each group", () => {
    const writes = ALL.flatMap((s) => s.writes);
    const cases = NARROWED.flatMap(([form, , , , only]) => only.map((g) => `${g} ${form}`));
    expect(c.FORMS.flatMap((f) => f.groups.map((g) => `${g} ${f.name}`)).sort()).toEqual(
        cases.sort(),
    );
    for (const f of c.FORMS) {
        // A form with values or adds is sent in a group only through a write that it changes.
        const changed = Object.keys({ ...f.values, ...f.adds });
        const sent = writes.filter((w) => changed.length === 0 || changed.includes(w.id));
        for (const g of f.groups) expect(sent.map((w) => w.batch ?? w.id)).toContain(g);
        for (const [id, values] of Object.entries(f.values ?? {})) {
            const w = writes.find((x) => x.id === id);
            expect(f.groups).toContain(w?.batch ?? w?.id);
            expect(Object.keys(w?.fields ?? {})).toEqual(
                expect.arrayContaining(Object.keys(values)),
            );
        }
        for (const id of f.leaves ?? []) {
            const w = writes.find((x) => x.id === id);
            expect(f.groups).toContain(w?.batch ?? w?.id);
            expect(writes.some((x) => x.batch === w?.batch && !f.leaves?.includes(x.id))).toBe(
                true,
            );
        }
        for (const [id, adds] of Object.entries(f.adds ?? {})) {
            const w = writes.find((x) => x.id === id);
            expect(f.groups).toContain(w?.batch ?? w?.id);
            // A field the write has goes as another type only when the form leaves the fixture's out.
            for (const field of Object.keys(adds))
                if (!(field in (f.values?.[id] ?? {})) || f.values?.[id]?.[field] !== undefined)
                    expect(w?.fields).not.toHaveProperty(field);
        }
    }
});

test.each(NARROWED)(
    "%s: a rule narrowed %s fails that form's rows and no other",
    async (form, _to, needle, narrowed, only) => {
        expect(h.RULES.split(needle)).toHaveLength(2);
        const rules = h.RULES.replace(needle, narrowed);
        // The first shape set that sends these groups: compat-1, or a later one for a write it does not have.
        const set = ALL.find((s) => only.every((g) => c.groups(s).some((x) => x.key === g)));
        if (set === undefined) throw new Error(`no shape set sends ${only.join(", ")}`);
        const failures = await c.runCompat(rules, [set], { only });
        const rows = c
            .groups(set)
            .filter((g) => only.includes(g.key))
            // An alternative that the form changes nothing of is not sent in it, as runCompat does.
            .filter((g) => {
                const f = c.FORMS.find((x) => x.name === form && x.groups.includes(g.key));
                const changed = { ...f?.values, ...f?.adds };
                return Object.keys(changed).length === 0 || g.writes.some((w) => w.id in changed);
            })
            .map((g) => `${set.shapeSet} ${g.name} ${form}`);
        expect(rows).not.toEqual([]);
        expect(failures.map((f) => f.split(": expected allowed")[0])).toEqual(rows);
    },
    h.SETUP_TIMEOUT,
);

// Documents as the app leaves them: BASE's household has made an invite, its member joined by one, half of all invite
// codes hold a - or a _, and everyone has a name. A rule narrowed to others fails these rows, and maybe more.
test.each([
    [
        "an owner's update to a household that made no invite",
        "&& ((before.ownerUid == request.auth.uid\n",
        "&& ((before.ownerUid == request.auth.uid && !('countedInvite' in before)\n",
        { "household.transfer": "as its actor", "household.delete": "as its actor" },
    ],
    [
        "a member doc's update to one without viaInvite",
        "&& ((uid == request.auth.uid && changed.hasOnly(['displayName'])",
        "&& !('viaInvite' in doc) && ((uid == request.auth.uid && changed.hasOnly(['displayName'])",
        { "user.rename": "by a member, not the owner", "household.transfer": "as its actor" },
    ],
    [
        "a member doc's delete to one with viaInvite, which a founder's never has",
        "allow delete: if signedIn() && deletesMember(hid, uid);",
        "allow delete: if signedIn() && 'viaInvite' in resource.data && deletesMember(hid, uid);",
        {
            "household.leave": "by the household's creator, who handed it over",
            "member.remove": HANDED,
        },
    ],
    [
        "a users doc without a household to one without a name",
        "return request.auth != null && request.auth.uid == uid;",
        "return request.auth.uid == uid && (resource.data.householdId != null || !('name' in resource.data));",
        {
            "user.delete": "as its actor",
            "household.create": "as its actor",
            "household.join": "as its actor",
        },
    ],
    [
        "an invite to a code of letters and digits",
        "_[A-Za-z0-9_-]{22}$')",
        "_[A-Za-z0-9]{22}$')",
        { "invite.create.window": "as its actor", "invite.create.counted": "as its actor" },
    ],
])(
    "a rule narrowed for %s fails each group",
    async (_what, needle, narrowed, rows) => {
        expect(h.RULES.split(needle)).toHaveLength(2);
        // A function, since $' in a replacement string has a meaning of its own.
        const rules = h.RULES.replace(needle, () => narrowed);
        const failures = await c.runCompat(rules, FIRST, { only: Object.keys(rows) });
        for (const [key, row] of Object.entries(rows)) {
            const g = FIRST.flatMap((s) => c.groups(s)).find((x) => x.key === key);
            expect(failures.join("\n")).toContain(`compat-1 ${String(g?.name)} ${row}: expected`);
        }
    },
    h.SETUP_TIMEOUT,
);
