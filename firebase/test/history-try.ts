import firebase from "firebase/compat/app";
import "firebase/compat/auth";
import "firebase/compat/firestore";

// M3-06.1: the try of the history queries on a real project (docs/adr/0006-history-logs.md), run by M3-07 on
// the throwaway project of M3-O8, whose rules are history-try.rules. It makes up two accounts and a list, and
// asks what the emulator already answered: may a query's range on `at` start at a time the rule reads with get()?
//   cd firebase && node test/history-try.ts <project id> <web API key>
// Needs Node 22.18 or later. One line per check; exit 1 if one fails. history.test.ts runs tryHistory on
// the emulator.
type Query = firebase.firestore.Query;
type Doc = firebase.firestore.QueryDocumentSnapshot;
type Time = firebase.firestore.Timestamp;
export interface Person {
    readonly uid: string;
    readonly db: firebase.firestore.Firestore;
}
interface User {
    readonly uid: string;
    getIdTokenResult(): Promise<{ claims: Record<string, unknown> }>;
    delete(): Promise<void>;
}
export interface Result {
    readonly check: string;
    readonly expected: string;
    readonly got: string;
}

export function target(args: string[]): { projectId: string; apiKey: string } {
    const [projectId, apiKey] = args;
    if (projectId === undefined || apiKey === undefined || args.length !== 2)
        throw new Error("usage: node test/history-try.ts <project id> <web API key>");
    if (projectId === "tally-c1a15") throw new Error("never on Tally's own project");
    return { projectId, apiKey };
}

const id = (n: number): string => `${String(n).padStart(8, "0")}${"x".repeat(12)}`;
const code = (e: unknown): string =>
    e instanceof Error && "code" in e ? String(e.code) : String(e);
const nameOf = (d: Doc): string => String(d.get("after.name"));
function timeIn(doc: firebase.firestore.DocumentSnapshot, field: string): Time {
    const time: unknown = doc.get(field);
    if (time instanceof firebase.firestore.Timestamp) return time;
    throw new Error(`no ${field}`);
}

// Alice makes a list and entry 0, shares the list with bob, then makes entries 1 to 20 offline; bob makes 21
// and 22 in a log of his own.
export async function tryHistory(alice: Person, bob: Person): Promise<Result[]> {
    const { FieldValue, Timestamp } = firebase.firestore;
    const NOW = FieldValue.serverTimestamp();
    const home = alice.db.collection("households").doc();
    const list = alice.db.collection("lists").doc();
    const item = list.collection("items").doc();
    const log = list.collection("history").doc();
    const own = log.collection("changes");
    const bobs = bob.db.doc(list.path).collection("history").doc();
    await home.set({ deleted: false });
    for (const { uid } of [alice, bob])
        await home.collection("members").doc(uid).set({ joinedAt: NOW });
    await list.set({ createdBy: alice.uid, sharedWith: null, historyFrom: NOW });
    await log.set({ uid: alice.uid, since: NOW });
    const change = (n: number, by = alice, into = own): Promise<void> => {
        const after = { name: `n${String(n)}` };
        const entry = { item: item.id, before: null, after, at: NOW, base: null };
        return by.db
            .batch()
            .set(by.db.doc(item.path), after)
            .set(into.doc(id(n)), entry)
            .commit();
    };
    await change(0);
    await list.update({ sharedWith: home.id, historyFrom: NOW });
    await alice.db.disableNetwork();
    const queued = Array.from({ length: 20 }, (_, i) => change(i + 1));
    await alice.db.enableNetwork();
    await Promise.all(queued);
    await bobs.set({ uid: bob.uid, since: NOW });
    for (const n of [21, 22]) await change(n, bob, bobs.collection("changes"));

    const results: Result[] = [];
    // Notes the names a query gives, in its order, or its error code; returns its documents.
    const ask = async (
        check: string,
        query: Query,
        expected: string[] | string,
    ): Promise<Doc[]> => {
        const text = typeof expected === "string" ? expected : expected.join(" ");
        try {
            const { docs } = await query.get({ source: "server" });
            results.push({ check, expected: text, got: docs.map(nameOf).join(" ") });
            return docs;
        } catch (e) {
            results.push({ check, expected: text, got: code(e) });
            return [];
        }
    };

    // Kept as it came, not through toMillis(): a time cut to milliseconds could lie before historyFrom.
    const from = timeIn(await list.get({ source: "server" }), "historyFrom");
    const shared = Array.from({ length: 20 }, (_, i) => `n${String(i + 1)}`);
    const newest = [...shared].reverse();
    const mine = await ask("my own log, newest first", own.orderBy("at", "desc"), [
        ...newest,
        "n0",
    ]);

    const his = bobs.collection("changes").orderBy("at", "desc");
    await ask("my own log, a member's, without a range", his, ["n22", "n21"]);

    const hers = bob.db.collection(own.path);
    const start = hers.where("at", ">=", from);
    await ask("another log from historyFrom on", start, shared);
    // The window ends at the time of n10; an entry of that same time is in it too. Without n10 it fails.
    const tenth = mine[10];
    const end = tenth === undefined ? from : timeIn(tenth, "at");
    const inWindow = mine.filter((d) => timeIn(d, "at") >= from && timeIn(d, "at") <= end);
    await ask(
        "another log, a window with both ends",
        start.where("at", "<=", end),
        tenth === undefined ? shared.slice(0, 10) : inWindow.map(nameOf).reverse(),
    );
    const page = start.orderBy("at", "desc").limit(5);
    const last = (await ask("another log, newest first, a page", page, newest.slice(0, 5))).at(-1);
    const next = last === undefined ? page : page.startAfter(last);
    await ask("another log, the next page", next, newest.slice(5, 10));
    await ask("denied: no start", hers, "permission-denied");
    const earlier = Timestamp.fromMillis(from.toMillis() - 1);
    await ask("denied: a start 1 ms earlier", hers.where("at", ">=", earlier), "permission-denied");

    // Closing my own log makes no call: with the list gone, a rule that reads it is refused. No query after this one.
    const closeMine = async (): Promise<string> => {
        await list.delete();
        await log.update({ uid: null, until: NOW });
        return "closed";
    };
    const check = "my own log closed, its list gone";
    results.push({ check, expected: "closed", got: await closeMine().catch(code) });
    return results;
}

// The new account's uid. Its token names the project the key belongs to: any other is not the one to try.
export async function account(user: User, projectId: string): Promise<string> {
    const { aud } = (await user.getIdTokenResult()).claims;
    if (aud === projectId) return user.uid;
    await user.delete();
    throw new Error(`the key is of project ${String(aud)}, not ${projectId}`);
}

export function report(results: Result[]): { lines: string[]; exitCode: number } {
    const lines = results.map(({ check, expected, got }) =>
        got === expected ? `ok   ${check}` : `FAIL ${check}: expected ${expected}, got ${got}`,
    );
    return { lines, exitCode: results.every((r) => r.got === r.expected) ? 0 : 1 };
}

async function person(config: ReturnType<typeof target>, name: string): Promise<Person> {
    const app = firebase.initializeApp(config, name);
    const secret = (): string => `${name}-${crypto.randomUUID()}`;
    const made = await app
        .auth()
        .createUserWithEmailAndPassword(`${secret()}@example.com`, secret());
    if (made.user === null) throw new Error("no account");
    return { uid: await account(made.user, config.projectId), db: app.firestore() };
}

export async function run(args: string[], make = person): Promise<ReturnType<typeof report>> {
    const config = target(args);
    try {
        return report(await tryHistory(await make(config, "alice"), await make(config, "bob")));
    } catch (e) {
        // tryHistory notes a refused query or closing as a result, so this is not the answer of one.
        return { lines: [`FAIL the setup, before any check: ${String(e)}`], exitCode: 1 };
    }
}

async function main(): Promise<void> {
    const { lines, exitCode } = await run(process.argv.slice(2));
    console.log(lines.join("\n"));
    process.exit(exitCode);
}

if (process.argv[1]?.endsWith("history-try.ts") === true) void main();
