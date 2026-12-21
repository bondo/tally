import * as path from "node:path";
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

test(
    "a rule that drops a field compat-1 writes fails the suite and names the fixture and the write",
    async () => {
        const failures = await c.runCompat(DROPPED, ALL.slice(0, 1), { only: CREATE });
        expect(failures).toHaveLength(1);
        expect(failures[0]).toContain("compat-1");
        expect(failures[0]).toContain("item.create");
        expect(failures[0]).toContain("allowed");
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
        expect(
            await c.runCompat(DROPPED, c.setsFrom(sets, "compat-1"), { only: CREATE }),
        ).toHaveLength(1);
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
        expect(failures.join("\n")).toMatch(/list\.rename.*(non-member|unverified).*denied/s);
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
        expect(failures.join("\n")).toContain("item.undo.noAdder");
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
        expect(failures.join("\n")).toMatch(
            /item\.create \+ item\.create\.list \[alone: item\.create\] as a non-member on its own uid: expected denied/,
        );
    },
    h.SETUP_TIMEOUT,
);

test("a stranger may join with the code, so its own-uid row is skipped, and the stranger has a users doc", () => {
    expect(c.SELF_SERVICE.has("household.join")).toBe(true);
    expect(c.BASE["users/zed"]).toEqual({ householdId: null });
});
