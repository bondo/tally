import * as fs from "node:fs";
import * as path from "node:path";
import * as fc from "fast-check";
import { details } from "./check";
import { type Case, withFuzz } from "./fuzz";

// A fuzz mutant's known case (M2-183). Every mutant is searched with seed 1, so the case that exposes
// it has a fixed number, kept in fuzz-cases.json (1 = the first case) and tried first. The number is
// only a shortcut: when that case does not expose the mutant, or there is no usable number, every
// case up to the cap runs, as without the file. So an old number costs time and never hides a mutant.
// A change to the case generator (fuzz.ts, fast-check) makes all of them old; RENEW finds them again.
const FILE = path.join(__dirname, "fuzz-cases.json");
export const RENEW = "cd firebase && npm run renew-fuzz-cases";

// The rules allow what the model denies: the only disagreement that exposes a mutant.
const WEAKER = "the emulator says allowed, the model denied";

// The case that exposed the mutant, and how many cases went to the emulator to find it.
export type Found = { at: number; sent: number };
export type Stale = { what: string; known: unknown; at: number };
type Search = { sent: number; failure: string | null };

async function search(rules: string, params: fc.Parameters<[Case]>): Promise<Search> {
    const runs: fc.RunDetails<[Case]>[] = [];
    await withFuzz(rules, async (property) => {
        runs.push(await details(property, params));
    });
    const [run] = runs;
    if (run === undefined) throw new Error("the fuzz reported no run");
    const { failed, numRuns, errorInstance: error } = run;
    const message = error instanceof Error ? error.message : String(error);
    return { sent: numRuns, failure: failed ? message : null };
}

// Finds the mutant `rules` in the cases 1 to `cap` of seed 1, `known` first, or throws. fast-check's
// path n - 1 is the n-th case: it skips the others without building them.
export async function find(rules: string, known: unknown, cap: number): Promise<Found> {
    const params = { seed: 1, endOnFailure: true };
    let sent = 0;
    if (typeof known === "number" && Number.isInteger(known) && known >= 1 && known <= cap) {
        const one = await search(rules, { ...params, path: String(known - 1), numRuns: 1 });
        if (one.failure?.includes(WEAKER)) return { at: known, sent: one.sent };
        sent = one.sent;
    }
    const all = await search(rules, { ...params, numRuns: cap });
    if (all.failure === null)
        throw new Error(`no case exposes the mutant up to ${String(cap)} (seed 1)`);
    if (!all.failure.includes(WEAKER))
        throw new Error(`seed 1, case ${String(all.sent)}: ${all.failure}`);
    return { at: all.sent, sent: sent + all.sent };
}

// A file that does not parse fails the tests; `{}` and RENEW repair it.
export function readCases(file = FILE): Record<string, unknown> {
    const parsed: unknown = JSON.parse(fs.readFileSync(file, "utf8"));
    if (typeof parsed !== "object" || parsed === null) throw new Error(`${file}: want an object`);
    return Object.fromEntries<unknown>(Object.entries(parsed));
}

export const staleReport = (stale: readonly Stale[]): string =>
    [
        "These mutants' numbers in firebase/test/fuzz-cases.json are out of date, so each was searched in full:",
        ...stale.map(
            ({ what, known, at }) =>
                `  ${what}: ${known === undefined ? "none" : JSON.stringify(known)}, now ${String(at)}`,
        ),
        `Renew them with: ${RENEW}`,
    ].join("\n");

// The file's text with the numbers found, in the order of `names` (the mutants), and no others.
export function renewed(
    stored: Record<string, unknown>,
    stale: readonly Stale[],
    names: readonly string[],
): string {
    const now = new Map([...Object.entries(stored), ...stale.map((s) => [s.what, s.at] as const)]);
    const kept = names.filter((name) => now.has(name)).map((name) => [name, now.get(name)]);
    return `${JSON.stringify(Object.fromEntries(kept), null, 2)}\n`;
}

// After a mutant file's tests: prints the numbers out of date and, to renew them, writes them.
// The three files run in three processes, so each reads the file again and replaces it in one step;
// should two do so in the same moment, one's numbers stay old and the next run prints them again.
export function settle(
    stale: readonly Stale[],
    names: readonly string[],
    renew: boolean,
    file = FILE,
): void {
    if (stale.length === 0) return;
    // Not console.warn: jest hides that of a passing file when an agent runs it.
    process.stderr.write(`${staleReport(stale)}\n`);
    if (!renew) return;
    const temporary = `${file}.${String(process.pid)}`;
    fs.writeFileSync(temporary, renewed(readCases(file), stale, names));
    fs.renameSync(temporary, file);
}
