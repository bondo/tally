import { execFileSync } from "node:child_process";
import * as path from "node:path";
import * as c from "./compat";

// M2-77 (owner decision 7577984652 item 1, docs/TESTING.md section 10): the supported floor beside the write-shape
// fixtures, and the refusal to lower it. The runner of the fixtures against the rules is M2-77.2.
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

describe("the floor file", () => {
    test("is valid: a shape set name and a version code that is null or a positive whole number", () => {
        expect(c.parseFloor('{"shapeSet":"compat-1","versionCode":null}')).toEqual(
            at("compat-1", null),
        );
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
        expect(c.lowered(at("compat-3", null), at("compat-2", null))).toBe(true);
        expect(c.lowered(at("compat-3", 20), at("compat-3", 19))).toBe(true);
        expect(c.lowered(at("compat-3", 20), at("compat-3", null))).toBe(true);
        expect(c.lowered(at("compat-1", 20), at("compat-2", null))).toBe(true);
        expect(c.lowered(at("compat-1", 20), at("compat-2", 5))).toBe(true);
        expect(c.lowered(at("compat-3", null), at("compat-3", null))).toBe(false);
        expect(c.lowered(at("compat-2", null), at("compat-3", null))).toBe(false);
        expect(c.lowered(at("compat-3", null), at("compat-3", 20))).toBe(false);
        expect(c.lowered(at("compat-1", 20), at("compat-2", 20))).toBe(false);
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
