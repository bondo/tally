import { execFileSync } from "node:child_process";
import * as fs from "node:fs";
import * as path from "node:path";
// M2-77 (docs/TESTING.md section 10): the checked-in write-shape sets (compat-N.json, from M2-76) and the supported
// floor (floor.json): which set is the oldest the rules must still accept, and the version code that first shipped it.
// The write parser and the scenarios are M2-77.2; the runner that sends each write to the rules is M2-77.3.
// A write's fields are checked by the parser (M2-77.2); here a shape set is its name and its writes.
export interface ShapeSet {
    shapeSet: string;
    writes: unknown[];
}
export interface Floor {
    shapeSet: string;
    versionCode: number | null;
}

const rank = (name: string): number => {
    const m = /^compat-(\d+)$/.exec(name);
    if (m === null) throw new Error(`not a shape set name: ${name}`);
    return Number(m[1]);
};

const isRecord = (v: unknown): v is Record<string, unknown> =>
    typeof v === "object" && v !== null && !Array.isArray(v);
const text = (o: Record<string, unknown>, key: string): string => {
    const v = o[key];
    if (typeof v !== "string") throw new Error(`compat: ${key} is not a string`);
    return v;
};
export function loadShapeSets(dir: string): ShapeSet[] {
    return fs
        .readdirSync(dir)
        .filter((f) => /^compat-\d+\.json$/.test(f))
        .map((f): ShapeSet => {
            const v: unknown = JSON.parse(fs.readFileSync(path.join(dir, f), "utf8"));
            if (!isRecord(v) || !Array.isArray(v.writes) || v.writes.length === 0)
                throw new Error(`${f}: no writes`);
            const name = text(v, "shapeSet");
            if (`${name}.json` !== f) throw new Error(`${f}: names the shape set ${name}`);
            return { shapeSet: name, writes: v.writes };
        })
        .sort((a, b) => rank(a.shapeSet) - rank(b.shapeSet));
}

export function parseFloor(source: string): Floor {
    const v: unknown = JSON.parse(source);
    const code = isRecord(v) ? v.versionCode : undefined;
    if (
        !isRecord(v) ||
        typeof v.shapeSet !== "string" ||
        !/^compat-\d+$/.test(v.shapeSet) ||
        !(code === null || (typeof code === "number" && Number.isInteger(code) && code > 0))
    ) {
        throw new Error(
            `floor.json: want {"shapeSet": "compat-N", "versionCode": null or a positive integer}`,
        );
    }
    return { shapeSet: v.shapeSet, versionCode: code };
}

export const readFloor = (dir: string): Floor =>
    parseFloor(fs.readFileSync(path.join(dir, "floor.json"), "utf8"));

// Runs git with these arguments and returns its output; throws when git exits non-zero.
export type Git = (args: string[]) => string;

export const gitIn =
    (cwd: string): Git =>
    (args) =>
        execFileSync("git", args, { cwd, encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] });

// The floor on `base` (default origin/main), or null when there is nothing to compare with: the base has no floor file
// yet (the PR that adds it), or the checkout has no such ref. A missing ref is only skipped outside CI (M2-77.1): the
// firebase job must have fetched main, or the comparison would pass without comparing.
export function readBaseFloor(base: string, git: Git, strict: boolean): Floor | null {
    try {
        git(["rev-parse", "--verify", "--quiet", `${base}^{commit}`]);
    } catch {
        if (strict) {
            throw new Error(
                `floor.json: the base ref ${base} is not in this checkout, so the floor cannot be compared with it; fetch it (fetch-depth: 0) or set GUARD_BASE`,
            );
        }
        return null;
    }
    let source: string;
    try {
        source = git(["show", `${base}:firebase/test/compat/floor.json`]);
    } catch {
        return null;
    }
    return parseFloor(source);
}

// The floor on $GUARD_BASE (default origin/main); CI=true (GitHub sets it) makes a missing base ref fail (M2-77.1).
export const readBaseFloorFromEnv = (env: NodeJS.ProcessEnv, git: Git): Floor | null =>
    readBaseFloor(env.GUARD_BASE ?? "origin/main", git, env.CI === "true");

// The shape sets from the floor up; a floor that names no shape set throws, so it cannot silently run nothing.
export function setsFrom(all: ShapeSet[], floor: string): ShapeSet[] {
    if (!all.some((s) => s.shapeSet === floor)) {
        throw new Error(
            `the floor names ${floor}, which is not a shape set (${all.map((s) => s.shapeSet).join(", ")})`,
        );
    }
    return all.filter((s) => rank(s.shapeSet) >= rank(floor));
}

// Lowering: a lower shape set, or a version code that falls or goes away where main has one, or that does not
// rise with the shape set.
export function lowered(main: Floor, now: Floor): boolean {
    if (rank(now.shapeSet) < rank(main.shapeSet)) return true;
    if (main.versionCode === null) return false;
    // One build ships one shape set, so a raise needs a version code above main's.
    const raised = rank(now.shapeSet) > rank(main.shapeSet);
    return (
        now.versionCode === null ||
        now.versionCode < main.versionCode ||
        (raised && now.versionCode === main.versionCode)
    );
}
