import { initializeTestEnvironment } from "@firebase/rules-unit-testing";
import * as h from "./harness";

// The mutant check (see #202): the real rules plus one block that opens a collection of PLAN section 3,
// or an unplanned one. The deny suite's own probes on that collection must then be allowed exactly for
// the clients and methods let in (so at least one assertFails of rules.test.ts fails), denied for the
// rest. The method mutants use the unplanned root collection, which no rule will open.
// The unplanned subcollections share one collection group, so its mutant is kept once (by name).
const named = [
    ...[...h.TEMPLATES, ...h.UNPLANNED].flatMap((t) => h.mutantsOf(t)),
    ...h.methodMutants(h.UNPLANNED_ROOT),
].map((m) => ({ ...m, name: `allow ${m.methods.join(", ")} on ${h.matchOf(m)} to ${m.who}` }));
const MUTANTS = [...new Map(named.map((m) => [m.name, m])).values()];

// Each mutant loads its rules and runs the probes on its collection (18 to 144); the first also opens
// the connections (about 1.6 s here), so the default 5 s per test is too close on a slow runner. Each test
// here opens its own environment, so each gets h.SETUP_TIMEOUT (M2-81; it was 30 s for the file).

test.each(MUTANTS)(
    "$name turns the deny suite red",
    async (mutant) => {
        const rules = h.mutate(h.RULES, mutant);
        const env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules } });
        try {
            await env.clearFirestore();
            const dbs = h.connect(env);
            const id = h.collectionIdOf(mutant.template);
            const shape = h.wholeCollection(mutant.template);
            const probes = h.PROBES.filter((p) =>
                mutant.group
                    ? h.collectionIdOf(p.path) === id
                    : h.wholeCollection(p.path) === shape,
            );
            const want = probes.map(
                (p) => `${p.client} ${p.op} ${p.path}: ${h.expected(mutant, p)}`,
            );
            // Killed: some probe of the deny suite is allowed. A failure here lists the probes, none allowed.
            expect(want).toContainEqual(expect.stringMatching(/: allowed$/));
            const got: string[] = [];
            await env.withSecurityRulesDisabled(async (admin) => {
                for (const p of probes) {
                    const result = await h.outcome(h.attempt(admin.firestore(), dbs[p.client], p));
                    got.push(`${p.client} ${p.op} ${p.path}: ${result}`);
                }
            });
            expect(got).toEqual(want);
        } finally {
            await env.cleanup();
        }
    },
    h.SETUP_TIMEOUT,
);

// A create left open but for its check of the document id (R1-01 of PR #1269): the deny suite's own
// probe must then be allowed, so its ids need the shape these rules ask for, or the check hides the hole.
// trace: M2-146
test.each([
    ["households/{hid}", "hid", "createsHousehold(hid)"],
    ["lists/{lid}", "lid", "createsList(lid)"],
    ["lists/{lid}/items/{iid}", "iid", "createsItem(lid, iid)"],
    ["lists/{lid}/history/{log}", "log", "makesLog(log, get(listDoc(lid)).data)"],
    ["lists/{lid}/history/{log}/changes/{cid}", "cid", "createsEntry(lid, log, cid)"],
])(
    "a create of %s that checks only the id turns the deny suite red",
    async (template, id, check) => {
        const from = `allow create: if signedIn() && ${check};`;
        expect(h.RULES.split(from)).toHaveLength(2);
        const open = `allow create: if signedIn() && ${id}.matches('^[A-Za-z0-9]{20}$');`;
        const rules = h.RULES.replace(from, () => open);
        const probes = h.PROBES.filter(
            (p) =>
                p.op === "create" &&
                p.client === "verified" &&
                h.wholeCollection(p.path) === h.wholeCollection(template),
        );
        expect(probes).toHaveLength(1);
        const env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules } });
        try {
            await env.clearFirestore();
            const db = h.connect(env).verified;
            await env.withSecurityRulesDisabled(async (admin) => {
                for (const p of probes)
                    expect(await h.outcome(h.attempt(admin.firestore(), db, p))).toBe("allowed");
            });
        } finally {
            await env.cleanup();
        }
    },
    h.SETUP_TIMEOUT,
);

// The negative case of h.verifiedOnly (M1-08): on rules whose signedIn() forgets email_verified, the
// unverified request to the caller's own member path is allowed, so the helper must fail. On the real
// rules it passes (base.test.ts).
test(
    "verifiedOnly turns red when signedIn() does not check email_verified",
    async () => {
        const rules = h.RULES.replace("request.auth.token.email_verified == true", "true");
        expect(rules).not.toBe(h.RULES);
        const env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules } });
        try {
            await env.clearFirestore();
            const own = h.instantiate("households/{hid}/members/{uid}");
            await expect(h.verifiedOnly(h.connect(env), (db) => db.doc(own).get())).rejects.toThrow(
                "Expected request to fail",
            );
        } finally {
            await env.cleanup();
        }
    },
    h.SETUP_TIMEOUT,
);
