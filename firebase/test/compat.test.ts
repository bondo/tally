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
        const base = process.env.GUARD_BASE ?? "origin/main";
        let source: string;
        try {
            source = execFileSync("git", ["show", `${base}:firebase/test/compat/floor.json`], {
                cwd: __dirname,
                encoding: "utf8",
                stdio: ["ignore", "pipe", "ignore"],
            });
        } catch {
            // main has no floor yet (the PR that adds it), or the checkout holds no main to read (M2-77.1).
            return;
        }
        expect(c.lowered(c.parseFloor(source), FLOOR)).toBe(false);
    });
});
