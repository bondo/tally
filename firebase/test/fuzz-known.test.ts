import * as fs from "node:fs";
import * as os from "node:os";
import * as path from "node:path";
import { find, type Found, readCases, RENEW, renewed, settle, staleReport } from "./fuzz-known";
import { MUTANTS, RUNS, TIMEOUT } from "./fuzz-mutants";
import * as h from "./harness";

// M2-183: a mutant's known case (fuzz-cases.json) is only a shortcut. Whatever its number, the
// mutant is found, or the full search says that no case exposes it. The mutant here is one of the
// list that seed 1 finds early, so each full search is short.
jest.setTimeout(TIMEOUT);
const [, FROM, TO] = MUTANTS.find(([what]) => what.endsWith("(R4-01)")) ?? ["", "", ""];
const MUTATED = h.RULES.replace(FROM, TO);
const NOT_FOUND = "no case exposes the mutant";

describe("a mutant's known case", () => {
    let first: Found; // what the full search finds: the first case that exposes the mutant

    beforeAll(async () => {
        expect(h.RULES.split(FROM)).toHaveLength(2);
        first = await find(MUTATED, undefined, RUNS);
    });

    // trace: M2-183
    test("a missing number runs the full search, one case after the other", () => {
        expect(first.at).toBeGreaterThan(1);
        expect(first.at).toBeLessThan(500); // or pick another mutant: the tests below search it again
        expect(first.sent).toBe(first.at);
    });

    // trace: M2-183
    test("the right number finds the mutant with that one case, the cap itself included", async () => {
        expect(await find(MUTATED, first.at, RUNS)).toEqual({ at: first.at, sent: 1 });
        expect(await find(MUTATED, first.at, first.at)).toEqual({ at: first.at, sent: 1 });
    });

    // The case before the first one that exposes the mutant does not expose it.
    // trace: M2-183
    test("a wrong number falls back to the full search and still finds the mutant", async () => {
        const wrong = first.at - 1;
        expect(await find(MUTATED, wrong, RUNS)).toEqual({ at: first.at, sent: 1 + first.at });
    });

    // trace: M2-183
    test.each<[string, unknown]>([
        ["one above the cap", RUNS + 1],
        ["zero", 0],
        ["negative", -1],
        ["a fraction", 1.5],
        ["a string", "1"],
        ["null", null],
    ])("a number that is no case is ignored, its case not sent: %s", async (_what, known) => {
        expect(await find(MUTATED, known, RUNS)).toEqual(first);
    });

    // The case above the cap would expose the mutant, so sending it would show here.
    // trace: M2-183
    test("a mutant whose only known case is above the cap is not found", async () => {
        const cap = first.at - 1;
        await expect(find(MUTATED, first.at, cap)).rejects.toThrow(
            `${NOT_FOUND} up to ${String(cap)}`,
        );
        await expect(find(MUTATED, undefined, cap)).rejects.toThrow(NOT_FOUND);
    });

    // trace: M2-183
    test("a mutant that changes nothing fails, with a number and without", async () => {
        await expect(find(h.RULES, first.at, first.at)).rejects.toThrow(NOT_FOUND);
        await expect(find(h.RULES, undefined, first.at)).rejects.toThrow(NOT_FOUND);
    });

    // Rules that deny what the model allows disagree with it too, but are not weaker.
    // trace: M2-183
    test("a mutant that only denies more fails, also at a case that shows it", async () => {
        const denies = h.RULES.replace("token.email_verified == true", "token.email_verified == 1");
        expect(denies).not.toBe(h.RULES);
        const at = await find(denies, undefined, RUNS).then(
            () => "found",
            (e: unknown) =>
                /case (\d+): the emulator says denied, the model allowed/.exec(String(e)),
        );
        expect(at).toHaveLength(2);
        const known = Number(at?.[1]);
        await expect(find(denies, known, RUNS)).rejects.toThrow("the emulator says denied");
    });
});

// trace: M2-183
test("the report names each number out of date, the case found and the command that renews them", () => {
    const report = staleReport([
        { what: "One (P1)", known: 12, at: 340 },
        { what: "Two (P2)", known: undefined, at: 5 },
        { what: "Three (P3)", known: 9001, at: 7 },
    ]);
    expect(report).toContain("One (P1): 12, now 340");
    expect(report).toContain("Two (P2): none, now 5");
    expect(report).toContain("Three (P3): 9001, now 7");
    expect(report).toContain(RENEW);
    const script = /npm run ([\w-]+)$/.exec(RENEW)?.[1] ?? "";
    const pack = fs.readFileSync(path.join(__dirname, "..", "package.json"), "utf8");
    expect(script).not.toBe("");
    expect(pack).toContain(`"${script}": "FUZZ_RENEW=1 firebase emulators:exec`);
});

// trace: M2-183
test("renewing replaces the numbers out of date, keeps the others, drops those of no mutant", () => {
    const stored = { One: 12, Two: 5, Gone: 7, Odd: "x" };
    const stale = [
        { what: "Three", known: undefined, at: 9 },
        { what: "One", known: 12, at: 340 },
    ];
    const names = ["One", "Two", "Three", "Four", "Odd"];
    expect(renewed(stored, stale, names)).toBe(
        `${JSON.stringify({ One: 340, Two: 5, Three: 9, Odd: "x" }, null, 2)}\n`,
    );
});

describe("after a mutant file's tests", () => {
    const STORED = '{ "One": 12, "Two": 5 }';
    const STALE = [{ what: "One", known: 12, at: 340 }];
    const NAMES = ["One", "Two"];
    let dir: string;
    let file: string;
    let print: jest.SpyInstance;

    beforeEach(() => {
        dir = fs.mkdtempSync(path.join(os.tmpdir(), "fuzz-cases-"));
        file = path.join(dir, "fuzz-cases.json");
        fs.writeFileSync(file, STORED);
        print = jest.spyOn(process.stderr, "write").mockReturnValue(true);
    });
    afterEach(() => {
        print.mockRestore();
        fs.rmSync(dir, { recursive: true });
    });

    // trace: M2-183
    test("no number out of date: nothing printed, nothing written", () => {
        settle([], NAMES, true, file);
        expect(print).not.toHaveBeenCalled();
        expect(fs.readFileSync(file, "utf8")).toBe(STORED);
    });

    // trace: M2-183
    test("a number out of date is printed, and written only when renewing", () => {
        settle(STALE, NAMES, false, file);
        expect(print).toHaveBeenCalledWith(`${staleReport(STALE)}\n`);
        expect(fs.readFileSync(file, "utf8")).toBe(STORED);
        settle(STALE, NAMES, true, file);
        expect(readCases(file)).toEqual({ One: 340, Two: 5 });
        expect(fs.readdirSync(dir)).toEqual(["fuzz-cases.json"]);
    });
});
