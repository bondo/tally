import { execFileSync } from "node:child_process";
import * as fs from "node:fs";
import * as os from "node:os";
import * as path from "node:path";
import * as c from "./compat";

// M2-77 (owner decision 7577984652 item 1, docs/TESTING.md section 10): the supported floor beside the write-shape
// fixtures, and the refusal to lower it. M2-77.2: the write parser, and a scenario for every write from the floor up.
// The runner of the fixtures against the rules is M2-77.3.
// trace: M2-77
const DIR = path.join(__dirname, "compat");
const ALL = c.loadShapeSets(DIR);
const FLOOR = c.readFloor(DIR);
const at = (shapeSet: string, versionCode: number | null): c.Floor => ({ shapeSet, versionCode });
const set = (n: number): c.ShapeSet => ({ shapeSet: `compat-${String(n)}`, writes: [] });
const FIRST = ALL[0] ?? { shapeSet: "compat-1", writes: [] };
const write = (id: string, extra: Partial<c.Write> = {}): c.Write => ({
    ...{ id, method: "update", path: "lists/{listId}", actor: "creator", batch: null, fields: {} },
    ...extra,
});

test("the fixtures load in order and the floor names one that exists", () => {
    expect(ALL.map((s) => s.shapeSet)[0]).toBe("compat-1");
    expect(ALL[0]?.writes.length).toBeGreaterThan(0);
    expect(c.setsFrom(ALL, FLOOR.shapeSet).length).toBeGreaterThan(0);
});

test("only the shape sets from the floor up are chosen; a floor naming a missing set fails", () => {
    const sets = [set(1), set(2), set(3)];
    expect(c.setsFrom(sets, "compat-1").map((s) => s.shapeSet)).toEqual([
        "compat-1",
        "compat-2",
        "compat-3",
    ]);
    expect(c.setsFrom(sets, "compat-3").map((s) => s.shapeSet)).toEqual(["compat-3"]);
    expect(() => c.setsFrom(sets, "compat-4")).toThrow("compat-4");
    expect(() => c.setsFrom(sets, "floor")).toThrow("floor");
});

describe("loading the fixtures", () => {
    const dir = (files: Record<string, string>): string => {
        const d = fs.mkdtempSync(path.join(os.tmpdir(), "compat-"));
        for (const [name, body] of Object.entries(files))
            fs.writeFileSync(path.join(d, name), body);
        return d;
    };
    const body = (name: string, writes: unknown[] = [write("a")]): string =>
        JSON.stringify({ shapeSet: name, writes });

    test("returns the shape sets in numeric order, whatever the file order, and ignores floor.json", () => {
        const d = dir({
            "compat-10.json": body("compat-10"),
            "compat-2.json": body("compat-2"),
            "compat-1.json": body("compat-1"),
            "floor.json": '{"shapeSet":"compat-1","versionCode":null}',
        });
        expect(c.loadShapeSets(d).map((x) => x.shapeSet)).toEqual([
            "compat-1",
            "compat-2",
            "compat-10",
        ]);
    });

    test("refuses a shape set that is not named compat-N, one with no writes and one that is not an object", () => {
        expect(() => c.loadShapeSets(dir({ "compat-1.json": body("one") }))).toThrow("one");
        expect(() => c.loadShapeSets(dir({ "compat-1.json": body("xcompat-1") }))).toThrow(
            "xcompat-1",
        );
        // A valid name in the wrong file: a fixture copied to compat-2.json with its shapeSet left at compat-1.
        expect(() => c.loadShapeSets(dir({ "compat-2.json": body("compat-1") }))).toThrow(
            "compat-2.json",
        );
        expect(() => c.loadShapeSets(dir({ "compat-1.json": body("compat-1", []) }))).toThrow(
            "compat-1",
        );
        expect(() => c.loadShapeSets(dir({ "compat-1.json": '{"shapeSet":"compat-1"}' }))).toThrow(
            "writes",
        );
        expect(() => c.loadShapeSets(dir({ "compat-1.json": "[]" }))).toThrow();
    });

    // trace: M2-77.2
    test("reads each write: its method, path, actor, batch and the type name of each field", () => {
        const w = { ...write("item.tick", { batch: "item.tick" }), fields: { have: "bool" } };
        expect(c.loadShapeSets(dir({ "compat-1.json": body("compat-1", [w]) }))[0]?.writes).toEqual(
            [w],
        );
    });

    // M2-77.2 negative cases: each names the write it refuses.
    // trace: M2-77.2
    test.each([
        ["an unknown method", { method: "put" }, /list\.rename.*method put/],
        ["an unknown actor", { actor: "stranger" }, /list\.rename.*actor stranger/],
        ["a field type that is not a string", { fields: { name: 1 } }, /list\.rename\.name/],
        ["a missing method", { method: undefined }, /list\.rename.*method/],
        ["fields that are not an object", { fields: ["name"] }, /list\.rename.*fields/],
        ["a batch that is neither null nor a string", { batch: 3 }, /list\.rename.*batch/],
        ["a missing batch", { batch: undefined }, /list\.rename.*batch/],
        ["a missing path", { path: undefined }, /list\.rename.*path/],
    ])("refuses %s, naming the write", (_name, bad, message) => {
        const w = { ...write("list.rename"), ...bad };
        expect(() => c.loadShapeSets(dir({ "compat-1.json": body("compat-1", [w]) }))).toThrow(
            message,
        );
    });

    // trace: M2-77.2
    test("refuses a write that is not an object or has no id", () => {
        expect(() => c.loadShapeSets(dir({ "compat-1.json": body("compat-1", ["x"]) }))).toThrow(
            "not an object",
        );
        const noId = { ...write("a"), id: undefined };
        expect(() => c.loadShapeSets(dir({ "compat-1.json": body("compat-1", [noId]) }))).toThrow(
            "id",
        );
    });
});

// trace: M2-77.2
describe("the scenarios", () => {
    const SUPPORTED = c.setsFrom(ALL, FLOOR.shapeSet);

    test("every write of every shape set from the floor up has a scenario", () => {
        expect(SUPPORTED.length).toBeGreaterThan(0);
        expect(c.uncovered(SUPPORTED)).toEqual([]);
    });

    test("a write whose group has no scenario is named with its shape set", () => {
        const s: c.ShapeSet = {
            shapeSet: "compat-9",
            writes: [
                write("list.rename"),
                write("list.archive"),
                write("item.x", { batch: "item.bulk" }),
                write("item.y", { batch: "item.tick" }),
                // Names an Object.prototype member: not a scenario either (R1-03).
                write("constructor"),
                write("item.z", { batch: "toString" }),
            ],
        };
        expect(c.uncovered([s])).toEqual([
            "compat-9 list.archive",
            "compat-9 item.x",
            "compat-9 constructor",
            "compat-9 item.z",
        ]);
    });

    test("every write from the floor up is sent in some scenario, alternatives included", () => {
        for (const s of SUPPORTED)
            expect([...new Set(c.sentWrites(s))].sort()).toEqual(s.writes.map((w) => w.id).sort());
    });

    test("two alternatives for one document go in two scenarios, each with the rest of the group", () => {
        const item = "lists/{listId}/items/{itemId}";
        const s: c.ShapeSet = {
            shapeSet: "compat-9",
            writes: [
                write("undo.a", { method: "set", path: item, batch: "undo" }),
                write("undo.b", { method: "set", path: item, batch: "undo" }),
                write("undo.list", { batch: "undo" }),
                write("list.rename"),
            ],
        };
        expect(c.sentWrites(s)).toEqual([
            "undo.a",
            "undo.list",
            "undo.b",
            "undo.list",
            "list.rename",
        ]);
        // Each scenario keeps its group's key, which picks its patch in SCENARIOS.
        expect(c.groups(s).map((g) => [g.key, g.name])).toEqual([
            ["undo", "undo.a + undo.list"],
            ["undo", "undo.b + undo.list"],
            ["list.rename", "list.rename"],
        ]);
    });

    test("writes to one document with different methods are not alternatives", () => {
        const s: c.ShapeSet = {
            shapeSet: "compat-9",
            writes: [
                write("move.set", { method: "set", batch: "move" }),
                write("move.delete", { method: "delete", batch: "move" }),
            ],
        };
        expect(c.sentWrites(s)).toEqual(["move.set", "move.delete"]);
        // One scenario holding both: sentWrites alone reads the same if they were split in two (R1-04).
        expect(c.groups(s).map((g) => [g.key, g.name])).toEqual([
            ["move", "move.set + move.delete"],
        ]);
    });

    test("writes of one batch with the same method on different documents stay in one scenario", () => {
        const s: c.ShapeSet = {
            shapeSet: "compat-9",
            writes: [
                write("leave.member", {
                    method: "delete",
                    path: "households/{householdId}/members/{uid}",
                    batch: "leave",
                }),
                write("leave.invite", { method: "delete", path: "invites/{code}", batch: "leave" }),
            ],
        };
        expect(c.groups(s).map((g) => [g.key, g.name])).toEqual([
            ["leave", "leave.member + leave.invite"],
        ]);
    });

    test("in compat-1 only item.undo has alternatives: one scenario per other group", () => {
        const keys = c.groups(FIRST).map((g) => g.key);
        expect(keys.filter((k) => k === "item.undo")).toHaveLength(3);
        expect(keys.filter((k) => k !== "item.undo")).toEqual(
            [...new Set(FIRST.writes.map((w) => w.batch ?? w.id))].filter((k) => k !== "item.undo"),
        );
    });
});

// trace: M3-15.3.1
// The entry of a change holds maps (M3.md H7): a field in one is "after/name" in a fixture.
describe("a field inside a map", () => {
    const item = "lists/{listId}/items/{itemId}";
    const path = "lists/{listId}/history/{logId}/changes/{entryId}";
    const batch = (itemFields: Fields, entryFields: Fields): c.Write[] => [
        write("x.item", { path: item, fields: itemFields }),
        write("x.entry", { method: "set", path, fields: entryFields }),
    ];
    type Fields = Record<string, string>;
    const EDIT = { name: "string", releaseYear: "delete" };
    const ENTRY = { "before/name": "string", "before/releaseYear": "int", "after/name": "string" };
    // An edit that clears a year and nothing else: a fixture records its empty after as a field of its own.
    const CLEARED = { after: "emptyMap", "before/releaseYear": "int", name: "string" };
    const form = (values: c.Form["values"], adds?: c.Form["adds"]): c.Form => ({
        ...{ name: "a form", groups: ["x"], values, adds },
    });

    test("goes in its map, and after holds what the item's write of the batch sends", () => {
        const [sent, entry] = c.dataOf(batch(EDIT, ENTRY), "bob");
        expect(Object.keys(entry ?? {})).toEqual(["before", "after"]);
        expect(entry?.before).toEqual({ name: "Milk", releaseYear: 2000 });
        expect(entry?.after).toEqual({ name: sent?.name });
        const longer = form({ "x.item": { name: "Oat milk" } });
        expect(c.dataOf(batch(EDIT, ENTRY), "bob", longer)[1]?.after).toEqual({ name: "Oat milk" });
    });

    test("is left out of after with the item's own, and the map stays, empty", () => {
        const alone = form(
            {
                "x.item": { name: undefined },
                "x.entry": { "before/name": undefined },
            },
            { "x.entry": { name: "Milk" } },
        );
        expect(c.dataOf(batch(EDIT, ENTRY), "bob", alone)[1]).toEqual({
            ...{ before: { releaseYear: 2000 }, after: {}, name: "Milk" },
        });
    });

    test.each<[string, Fields, Fields, c.Form | undefined, RegExp]>([
        [
            "a field the item's write has not",
            EDIT,
            { "after/have": "bool" },
            undefined,
            /after\/have/,
        ],
        [
            "another type than there",
            EDIT,
            { "after/releaseYear": "int" },
            undefined,
            /after\/releaseYear/,
        ],
        [
            "a value of its own in after",
            EDIT,
            ENTRY,
            form({ "x.entry": { "after/name": "Oat" } }),
            /x\.entry\.after\/name/,
        ],
        // What a form adds goes past the check of the types, so it adds nothing to a map, nor to the item of an entry.
        [
            "an added field in a map",
            EDIT,
            ENTRY,
            form({}, { "x.entry": { "before/have": true } }),
            /x\.entry\.before\/have/,
        ],
        [
            "an added map",
            EDIT,
            ENTRY,
            form({}, { "x.entry": { after: { have: true } } }),
            /x\.entry\.after/,
        ],
        [
            "an added map of what was before",
            EDIT,
            { name: "string" },
            form({}, { "x.entry": { before: { have: true } } }),
            /x\.entry\.before/,
        ],
        [
            "a field added to the item, which after would lack",
            EDIT,
            ENTRY,
            form({}, { "x.item": { have: true } }),
            /x\.item\.have/,
        ],
        [
            "a field added to the item of an entry whose after is empty",
            { releaseYear: "delete" },
            CLEARED,
            form({}, { "x.item": { name: "Oat" } }),
            /x\.item\.name/,
        ],
        ["a map in a map", EDIT, { "before/a/b": "int" }, undefined, /x\.entry\.before\/a\/b/],
    ])("refuses %s, naming the write and the field", (_what, itemFields, entry, f, message) => {
        expect(() => c.dataOf(batch(itemFields, entry), "bob", f)).toThrow(message);
    });

    test("refuses an override of a field in after, which the item's value would hide", () => {
        c.OVERRIDES["x.entry"] = { "after/name": "Oat" };
        try {
            expect(() => c.dataOf(batch(EDIT, ENTRY), "bob")).toThrow(/x\.entry\.after\/name/);
        } finally {
            delete c.OVERRIDES["x.entry"];
        }
    });
});

describe("the floor file", () => {
    test("is valid: a shape set name and a version code that is null or a positive whole number", () => {
        expect(c.parseFloor('{"shapeSet":"compat-1","versionCode":null}')).toEqual(
            at("compat-1", null),
        );
        expect(c.parseFloor('{"shapeSet":"compat-3","versionCode":12}').versionCode).toBe(12);
        expect(c.parseFloor('{"shapeSet":"compat-3","versionCode":1}').versionCode).toBe(1);
        for (const bad of [
            "{}",
            '{"shapeSet":"compat-1"}',
            '{"shapeSet":"one","versionCode":null}',
            '{"shapeSet":"compat-1","versionCode":0}',
            '{"shapeSet":"compat-1","versionCode":-1}',
            '{"shapeSet":"compat-1","versionCode":1.5}',
            '{"shapeSet":"compat-1","versionCode":"7"}',
            "[]",
        ]) {
            expect(() => c.parseFloor(bad)).toThrow();
        }
    });

    test("lowering it below main's value is refused; equal and higher pass", () => {
        expect(c.lowered(at("compat-3", null), at("compat-2", null))).toBe(true);
        expect(c.lowered(at("compat-3", 20), at("compat-3", 19))).toBe(true);
        expect(c.lowered(at("compat-3", 20), at("compat-3", null))).toBe(true);
        expect(c.lowered(at("compat-1", 20), at("compat-2", null))).toBe(true);
        expect(c.lowered(at("compat-1", 20), at("compat-2", 5))).toBe(true);
        expect(c.lowered(at("compat-3", null), at("compat-3", null))).toBe(false);
        expect(c.lowered(at("compat-2", null), at("compat-3", null))).toBe(false);
        expect(c.lowered(at("compat-3", null), at("compat-3", 20))).toBe(false);
        // One build ships one shape set, so a raise needs a version code above main's.
        expect(c.lowered(at("compat-1", 20), at("compat-2", 20))).toBe(true);
        expect(c.lowered(at("compat-1", 20), at("compat-2", 21))).toBe(false);
        expect(c.lowered(at("compat-3", 20), at("compat-3", 21))).toBe(false);
        expect(c.lowered(at("compat-3", 20), at("compat-3", 20))).toBe(false);
    });

    test("is not lower than the one on main, where main has one", () => {
        const main = c.readBaseFloorFromEnv(process.env, c.gitIn(__dirname));
        if (main !== null) expect(c.lowered(main, FLOOR)).toBe(false);
    });
});

// trace: M2-77.1
// M2-77.1: the firebase job checks out one commit, so main was missing there and the comparison above passed without
// comparing. Where CI is set, a base ref that does not exist fails; elsewhere it still skips.
describe("reading main's floor", () => {
    const MAIN = '{"shapeSet":"compat-2","versionCode":null}';
    const fake =
        (haveRef: boolean, file: string | undefined, calls: string[][] = []): c.Git =>
        (args) => {
            calls.push(args);
            if (args[0] === "rev-parse" && !haveRef) throw new Error("no such ref");
            if (args[0] !== "show") return "";
            if (file === undefined) throw new Error("no such path");
            return file;
        };

    test("returns the parsed floor of the base ref, read with git show of that ref's floor.json", () => {
        const calls: string[][] = [];
        for (const strict of [false, true]) {
            expect(c.readBaseFloor("origin/main", fake(true, MAIN, calls), strict)).toEqual(
                at("compat-2", null),
            );
        }
        expect(
            calls.some((a) => a.join(" ") === "show origin/main:firebase/test/compat/floor.json"),
        ).toBe(true);
    });

    test("a base ref that does not exist is skipped locally and fails where CI is set, naming the ref", () => {
        expect(c.readBaseFloor("origin/main", fake(false, MAIN), false)).toBeNull();
        expect(() => c.readBaseFloor("origin/main", fake(false, MAIN), true)).toThrow(
            "origin/main",
        );
        expect(() => c.readBaseFloor("origin/release", fake(false, MAIN), true)).toThrow(
            "origin/release",
        );
    });

    test("from the environment: CI=true makes a missing ref fail, anything else skips it; GUARD_BASE names the ref", () => {
        const missing = fake(false, MAIN);
        expect(() => c.readBaseFloorFromEnv({ CI: "true" }, missing)).toThrow("origin/main");
        expect(() =>
            c.readBaseFloorFromEnv({ CI: "true", GUARD_BASE: "origin/dev" }, missing),
        ).toThrow("origin/dev");
        for (const env of [{}, { CI: "false" }, { CI: "" }, { GUARD_BASE: "origin/dev" }]) {
            expect(c.readBaseFloorFromEnv(env, missing)).toBeNull();
        }
        const calls: string[][] = [];
        expect(c.readBaseFloorFromEnv({ CI: "true" }, fake(true, MAIN, calls))).toEqual(
            at("compat-2", null),
        );
        expect(
            c.readBaseFloorFromEnv({ GUARD_BASE: "origin/dev" }, fake(true, MAIN, calls)),
        ).toEqual(at("compat-2", null));
        const shown = calls.filter((a) => a[0] === "show").map((a) => a[1]);
        expect(shown).toEqual([
            "origin/main:firebase/test/compat/floor.json",
            "origin/dev:firebase/test/compat/floor.json",
        ]);
    });

    test("a base ref without a floor file is the PR that adds it: no floor to compare, in CI too", () => {
        expect(c.readBaseFloor("origin/main", fake(true, undefined), false)).toBeNull();
        expect(c.readBaseFloor("origin/main", fake(true, undefined), true)).toBeNull();
    });

    test("a floor file on main that does not parse fails, in CI or not", () => {
        for (const strict of [false, true]) {
            expect(() => c.readBaseFloor("origin/main", fake(true, "not json"), strict)).toThrow();
            expect(() => c.readBaseFloor("origin/main", fake(true, "{}"), strict)).toThrow(
                "floor.json",
            );
        }
    });

    test("the real git runner throws for a ref a repository does not have, so CI cannot pass without main", () => {
        const dir = fs.mkdtempSync(path.join(os.tmpdir(), "compat-git-"));
        try {
            execFileSync("git", ["init", "--quiet"], { cwd: dir });
            expect(c.readBaseFloor("origin/main", c.gitIn(dir), false)).toBeNull();
            expect(() => c.readBaseFloor("origin/main", c.gitIn(dir), true)).toThrow("origin/main");
        } finally {
            fs.rmSync(dir, { recursive: true, force: true });
        }
    });
});
