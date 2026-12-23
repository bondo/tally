import firebase from "firebase/compat/app";
import "firebase/compat/auth";
import "firebase/compat/firestore";

// M3-06: the try of the history query on a real project (docs/adr/0006-history-logs.md), run by M3-07 on the
// throwaway project of M3-O8, whose rules are history-try.rules. It makes up two accounts and a list, and asks
// what the emulator already answered: is a range on `at` allowed against a time the rule reads with get()?
//   cd firebase && node test/history-try.ts <project id> <web API key>
// Needs Node 22.18 or later. One line per check; exit 1 if one is not ok. history.test.ts runs tryHistory on the
// emulator.
type Db = firebase.firestore.Firestore;
export interface Person {
    readonly uid: string;
    readonly db: Db;
}
export interface Result {
    readonly check: string;
    readonly ok: boolean;
}

export function target(args: string[]): { projectId: string; apiKey: string } {
    const [projectId, apiKey] = args;
    if (projectId === undefined || apiKey === undefined || args.length !== 2)
        throw new Error("usage: node test/history-try.ts <project id> <web API key>");
    if (projectId === "tally-c1a15") throw new Error("never on Tally's own project");
    return { projectId, apiKey };
}

// The after.name of each entry, in the result's order, or the error code.
async function names(query: firebase.firestore.Query): Promise<string> {
    try {
        const { docs } = await query.get({ source: "server" });
        return docs.map((d) => String(d.get("after.name"))).join(" ");
    } catch (e) {
        return e instanceof Error && "code" in e ? String(e.code) : String(e);
    }
}

// Alice makes a list and an entry, shares it with bob, then makes 20 more offline.
export async function tryHistory(alice: Person, bob: Person): Promise<Result[]> {
    const NOW = firebase.firestore.FieldValue.serverTimestamp();
    const home = alice.db.collection("households").doc();
    const list = alice.db.collection("lists").doc();
    const item = list.collection("items").doc();
    const log = list.collection("history").doc(alice.uid);
    await home.set({ deleted: false });
    for (const { uid } of [alice, bob]) await home.collection("members").doc(uid).set({});
    await list.set({ createdBy: alice.uid, sharedWith: null, historyFrom: NOW });
    await log.set({ since: NOW });
    const change = (n: number): Promise<void> => {
        const [name, id] = [`n${String(n)}`, `${String(n).padStart(8, "0")}${"x".repeat(12)}`];
        const entry = { item: item.id, before: null, after: { name }, at: NOW };
        const batch = alice.db.batch().set(item, { name });
        return batch.set(log.collection("changes").doc(id), { ...entry, base: null }).commit();
    };
    await change(0);
    await list.update({ sharedWith: home.id, historyFrom: NOW });
    await alice.db.disableNetwork();
    const queued = Array.from({ length: 20 }, (_, i) => change(i + 1));
    await alice.db.enableNetwork();
    await Promise.all(queued);

    const from: unknown = (await list.get({ source: "server" })).get("historyFrom");
    if (!(from instanceof firebase.firestore.Timestamp)) throw new Error("no historyFrom");
    const earlier = firebase.firestore.Timestamp.fromMillis(from.toMillis() - 1);
    const own = log.collection("changes");
    const hers = bob.db.collection(own.path);
    const shared = Array.from({ length: 20 }, (_, i) => `n${String(i + 1)}`);
    const newest = [...shared].reverse();
    const checks: [string, firebase.firestore.Query, string][] = [
        ["my own log, newest first", own.orderBy("at", "desc"), [...newest, "n0"].join(" ")],
        ["another log from historyFrom on", hers.where("at", ">=", from), shared.join(" ")],
        [
            "another log, newest first, a page",
            hers.where("at", ">=", from).orderBy("at", "desc").limit(5),
            newest.slice(0, 5).join(" "),
        ],
        ["denied: no start", hers, "permission-denied"],
        ["denied: a start 1 ms earlier", hers.where("at", ">=", earlier), "permission-denied"],
    ];
    const results: Result[] = [];
    for (const [check, query, expected] of checks) {
        const got = await names(query);
        results.push({ check, ok: got === expected });
        if (got !== expected) console.log(`${check}: expected ${expected}, got ${got}`);
    }
    return results;
}

async function person(config: ReturnType<typeof target>, name: string): Promise<Person> {
    const app = firebase.initializeApp(config, name);
    const secret = (): string => `${name}-${crypto.randomUUID()}`;
    const made = await app
        .auth()
        .createUserWithEmailAndPassword(`${secret()}@example.com`, secret());
    if (made.user === null) throw new Error("no account");
    return { uid: made.user.uid, db: app.firestore() };
}

async function main(): Promise<void> {
    const config = target(process.argv.slice(2));
    const results = await tryHistory(await person(config, "alice"), await person(config, "bob"));
    for (const { check, ok } of results) console.log(`${ok ? "ok  " : "FAIL"} ${check}`);
    process.exit(results.every((r) => r.ok) ? 0 : 1);
}

if (process.argv[1]?.endsWith("history-try.ts") === true) void main();
