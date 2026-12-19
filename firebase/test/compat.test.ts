import { execFileSync } from "node:child_process";
import * as path from "node:path";
import * as c from "./compat";
import * as h from "./harness";

// M2-77 (owner decision 7577984652 item 1, docs/TESTING.md section 10): every write-shape fixture at or above the
// supported floor runs against firebase/firestore.rules, allowed as its actor and denied as a non-member and as an
// unverified token. The negative cases run on a copy of the rules made here, never the real file.
// trace: M2-77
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

test("every write of the floor and up is sent in some scenario, alternatives included", () => {
    const two: c.ShapeSet = {
        shapeSet: "compat-9",
        writes: FIRST.flatMap((x) => x.writes).filter((w) => w.batch === "item.undo"),
    };
    expect(two.writes).toHaveLength(4);
    expect([...new Set(c.sentWrites(two))].sort()).toEqual(two.writes.map((w) => w.id).sort());
    for (const set of FIRST)
        expect([...new Set(c.sentWrites(set))].sort()).toEqual(set.writes.map((w) => w.id).sort());
});

test("every fixture write is covered by a scenario of the suite", () => {
    expect(c.uncovered(ALL)).toEqual([]);
});

describe("the floor file", () => {
    test("is valid: a shape set name and a version code that is null or a positive whole number", () => {
        expect(c.parseFloor('{"shapeSet":"compat-1","versionCode":null}')).toEqual({
            shapeSet: "compat-1",
            versionCode: null,
        });
        expect(c.parseFloor('{"shapeSet":"compat-3","versionCode":12}').versionCode).toBe(12);
        for (const bad of [
            "{}",
            '{"shapeSet":"compat-1"}',
            '{"shapeSet":"one","versionCode":null}',
            '{"shapeSet":"compat-1","versionCode":0}',
            '{"shapeSet":"compat-1","versionCode":1.5}',
            '{"shapeSet":"compat-1","versionCode":"7"}',
            "[]",
        ]) {
            expect(() => c.parseFloor(bad)).toThrow();
        }
    });

    test("lowering it below main's value is refused; equal and higher pass", () => {
        const at = (shapeSet: string, versionCode: number | null): c.Floor => ({
            shapeSet,
            versionCode,
        });
        expect(c.lowered(at("compat-3", null), at("compat-2", null))).toBe(true);
        expect(c.lowered(at("compat-3", 20), at("compat-3", 19))).toBe(true);
        expect(c.lowered(at("compat-3", 20), at("compat-3", null))).toBe(true);
        expect(c.lowered(at("compat-3", null), at("compat-3", null))).toBe(false);
        expect(c.lowered(at("compat-2", null), at("compat-3", null))).toBe(false);
        expect(c.lowered(at("compat-3", null), at("compat-3", 20))).toBe(false);
        expect(c.lowered(at("compat-1", 20), at("compat-2", null))).toBe(true);
        expect(c.lowered(at("compat-1", 20), at("compat-2", 5))).toBe(true);
        expect(c.lowered(at("compat-1", 20), at("compat-2", 20))).toBe(false);
    });

    test("is not lower than the one on main, where main has one", () => {
        const base = process.env.GUARD_BASE ?? "origin/main";
        let text: string;
        try {
            text = execFileSync("git", ["show", `${base}:firebase/test/compat/floor.json`], {
                cwd: __dirname,
                encoding: "utf8",
                stdio: ["ignore", "pipe", "ignore"],
            });
        } catch {
            // main has no floor yet (the PR that adds it), or the checkout holds no main to read.
            return;
        }
        expect(c.lowered(c.parseFloor(text), FLOOR)).toBe(false);
    });
});
