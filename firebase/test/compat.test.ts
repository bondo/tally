import { execFileSync } from "node:child_process";
import * as fs from "node:fs";
import * as os from "node:os";
import * as path from "node:path";
import * as c from "./compat";

// M2-77 (owner decision 7577984652 item 1, docs/TESTING.md section 10): the supported floor beside the write-shape
// fixtures, and the refusal to lower it. The runner of the fixtures against the rules is M2-77.3.
// trace: M2-77
const DIR = path.join(__dirname, "compat");
const ALL = c.loadShapeSets(DIR);
const FLOOR = c.readFloor(DIR);
const at = (shapeSet: string, versionCode: number | null): c.Floor => ({ shapeSet, versionCode });
const set = (n: number): c.ShapeSet => ({ shapeSet: `compat-${String(n)}`, writes: [] });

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
    const body = (name: string, writes: unknown[] = [{ id: "a" }]): string =>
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
