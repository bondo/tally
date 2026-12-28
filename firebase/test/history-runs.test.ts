import fc from "fast-check";
import { TIMEOUT } from "./fuzz-mutants";
import * as h from "./harness";
import { breach, histories, type Judge, LIST, LOGS, play, reads, runs } from "./history-runs";
import * as m from "./model";

// M3-10 (M3.md H7 to H11, H18; PLAN 3.1, the History rows): random histories of one list (history-runs.ts). Replay a
// failure of the emulator's run with HISTORY_SEED and HISTORY_PATH (it prints both).
// trace: M3-10 ITEM-06.6
jest.setTimeout(TIMEOUT);
const RUNS = 150;

// The model as the judge, 1 ms a step, all after the start's times; the household's own writes are allowed.
let clock = 1;
const decide: Judge = (now, caller, r, kind) =>
    Promise.resolve({
        got: kind === "member" ? "allowed" : m.decide(now, caller, r),
        at: new Date(++clock),
    });

test("the model keeps what the history promises on every run, whoever reads whatever after each step", async () => {
    const judge: Judge = (now, caller, r, kind, memory) => {
        for (const uid of ["bob", "carol", "dan", "alice"])
            for (const read of reads(now)) {
                if (m.decide(now, { uid, auth: "verified" }, read) === "denied") continue;
                const broken = breach(memory, [now, now], uid, read);
                if (broken !== null) throw new Error(`${broken}: ${uid} ${JSON.stringify(read)}`);
            }
        return decide(now, caller, r, kind, memory);
    };
    await fc.assert(
        fc.asyncProperty(runs, async (steps) => {
            await play(steps, judge);
            // Else Node learns too late that the emulator closed an idle connection, and the next test's fetch fails.
            await new Promise(setImmediate);
        }),
        { seed: 1, numRuns: 500 },
    );
});

// Not vacuous: the emulator's number of runs allows and denies each kind of step (the household's, a uid put back and
// a list made again have one verdict), and meets what the promises are about.
const SAMPLE =
    "in the sample of seed %i every kind of step is allowed and denied, each promise at stake";
test.each([1, 2, 3])(SAMPLE, async (seed) => {
    const met = new Set<string>();
    const judge: Judge = async (now, caller, r, kind, memory) => {
        const { got, at } = await decide(now, caller, r, kind, memory);
        met.add(`${kind} ${got}`);
        const [path, list] = [r.op === "commit" ? r.writes[0]?.path : r.path, now.get(LIST)];
        // What the request would break if someone the entries are not kept for were allowed it.
        const next = r.op === "commit" ? m.apply(now, r.writes) : now;
        const broken = breach(memory, [now, next], "", r);
        const follows =
            !!list?.sharedWith && now.has(m.member(String(list.sharedWith), caller.uid));
        const who = list?.createdBy === caller.uid ? "the creator" : follows ? "a member" : "other";
        if (kind === "read" && broken !== null) met.add(`hidden: ${who} ${got}`);
        // Of those, what an earlier list left: only here is the creator of the list made again at stake.
        const left = new Map([...memory.hidden].filter(([, to]) => to === null));
        if (kind === "read" && breach({ ...memory, hidden: left }, [now, next], "", r))
            met.add(`left behind: ${who} ${got}`);
        if (kind === "drop" && broken?.startsWith("a log went"))
            met.add(`a kept log's delete: ${who} ${got}`);
        const log = LOGS.find((g) => path?.startsWith(g));
        if (["erase", "reopen"].includes(kind) && log && now.get(log)?.uid === null)
            met.add(`closed: ${kind} ${got}`);
        if (kind === "again" && [...memory.hidden.keys()].some((e) => now.has(e)))
            met.add("made again over entries");
        const entry = r.op === "commit" && kind === "entry" ? r.writes.at(-1) : undefined;
        const into = now.get(entry?.path.split("/").slice(0, 4).join("/") ?? "");
        if (entry && into?.uid === null) met.add(`closed: entry ${got}`);
        for (const key of ["name", "undoes", "redoes"])
            if (entry && key in entry.data) met.add(`entry with ${key} ${got}`);
        return { got, at };
    };
    for (const steps of fc.sample(runs, { seed, numRuns: RUNS })) await play(steps, judge);
    const both = "entry make close share start flag erase drop clear remove read".split(" ");
    const want = [
        ...[...both, "entry with name", "entry with undoes", "entry with redoes"].flatMap((k) => [
            ...[`${k} allowed`, `${k} denied`],
        ]),
        ...["member allowed", "again allowed", "made again over entries"],
        ...[
            "hidden: the creator allowed",
            "hidden: a member denied",
            "left behind: the creator denied",
        ],
        ...["a kept log's delete: the creator allowed", "a kept log's delete: a member denied"],
        ...["closed: entry denied", "closed: erase allowed", "closed: erase denied"],
        "closed: reopen denied",
    ];
    expect(want.filter((w) => !met.has(w))).toEqual([]);
    expect(met).not.toContain("reopen allowed");
});

test("the emulator and the model agree on every request of a history, and no promise is broken", async () => {
    const { HISTORY_SEED: seed, HISTORY_PATH: path } = process.env;
    const replay = seed ? { seed: Number(seed), path } : {};
    await histories(h.RULES, { numRuns: RUNS, ...replay });
});

// The negative cases: rules that break each promise. With the model's check on, a run finds the model's denial; with
// it off, the broken promise itself.
const CLOSES = "allow update: if signedIn() && closesLog(resource.data, request.resource.data)";
test.each<[string, string, string, string]>([
    [
        "a member reads what is from before historyFrom",
        "return resource.data.at >= historyStart(list) && followsList(list);",
        "return followsList(list);",
        "an entry from before historyFrom reached another member",
    ],
    [
        "a member reads what is left without its log",
        "|| readsEntries(get(listDoc(lid)).data));",
        "|| !exists(logDoc(lid, log)) && followsList(get(listDoc(lid)).data) || readsEntries(get(listDoc(lid)).data));",
        "an entry from before historyFrom reached another member",
    ],
    ["a log goes to someone else", "after.uid == null && ", "", "a log went to someone else"],
    [
        "a closed log takes an entry",
        "return log.uid == request.auth.uid && !deleting(list)",
        "return !deleting(list)",
        "a closed log took an entry",
    ],
    [
        "a closed log gets a uid again",
        CLOSES,
        `allow update: if signedIn() && resource.data.uid == null && request.resource.data.uid == request.auth.uid;\n        ${CLOSES}`,
        "a closed log got a uid again",
    ],
    [
        "a log is deleted while its list stays",
        "return deleting(list) && (resource == null",
        "return (resource == null",
        "a log lost an entry while its list stays",
    ],
    [
        "a member deletes a log with entries only the creator reads",
        "(resource == null || resource.data[time] >= historyStart(list))",
        "true",
        "a log went before an entry only the creator reads",
    ],
])("the runs find rules where %s", async (_what, from, to, broken) => {
    expect(h.RULES.split(from)).toHaveLength(2);
    const rules = h.RULES.replace(from, () => to);
    const params = { seed: 1, numRuns: 1000, endOnFailure: true };
    await expect(histories(rules, params)).rejects.toThrow(
        "the emulator says allowed, the model denied",
    );
    await expect(histories(rules, params, false)).rejects.toThrow(broken);
});
