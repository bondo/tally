import * as fs from "node:fs";
import * as path from "node:path";
import * as h from "./harness";
import { setupCalls } from "./hooks";

// Negative cases for the harness itself (no emulator): each check fails on the input it exists to catch.

const SAMPLE = `## 3. Data model (Firestore)

\`\`\`
users/{uid}         { householdId }   // a note
lists/{lid}         { kind,
                      name }
config/app          { minVersionCode }
\`\`\``;

test("planTemplates reads the first word of every unindented line of the data-model block", () => {
    expect(h.planTemplates(SAMPLE)).toEqual(["users/{uid}", "lists/{lid}", "config/app"]);
});

test.each([
    ["no data-model block", "## 3. Data model (Firestore)\n\nno block\n"],
    ["an empty block", "## 3. Data model (Firestore)\n\n```\n\n```\n"],
    ["a collection path", SAMPLE.replace("config/app", "config")],
    ["a word that is no path", SAMPLE.replace("config/app", "//")],
])("planTemplates throws on %s", (_name, plan) => {
    expect(() => h.planTemplates(plan)).toThrow();
});

// trace: M2-146
test("itemId gives each label an id of its own, of the auto-id shape", () => {
    const ids = ["i1", "i10", "1", "x".repeat(20)].map(h.itemId);
    expect(ids.filter((id) => !/^[A-Za-z0-9]{20}$/.test(id))).toEqual([]);
    expect(new Set(ids).size).toBe(ids.length);
});

test("instantiate gives each variable the id of its name and throws on an unknown name", () => {
    expect(h.instantiate("lists/{lid}/items/{iid}")).toBe(
        "lists/list0000000000000001/items/item0000000000000001",
    );
    expect(h.instantiate("config/app")).toBe("config/app");
    expect(h.instantiate("users/{uid}/unplanned/{doc}", { uid: "bob", doc: "x" })).toBe(
        "users/bob/unplanned/x",
    );
    expect(() => h.instantiate("lists/{xid}")).toThrow("{xid}");
});

test("mutants: each audience, the collection group, and one method at a time", () => {
    const all = h.METHODS.join(",");
    const names = [...h.mutantsOf("a/{b}"), ...h.methodMutants("a/{b}")].map(
        (m) => `${m.methods.join(",")} ${h.matchOf(m)} ${m.who}`,
    );
    expect(names).toEqual([
        `${all} /a/{d1} everyone`,
        `${all} /a/{d1} anonymous`,
        `${all} /a/{d1} unverified`,
        `${all} /a/{d1} verified`,
        `${all} /{path=**}/a/{doc} everyone`,
        "get /a/{d1} everyone",
        "list /a/{d1} everyone",
        "create /a/{d1} everyone",
        "update /a/{d1} everyone",
        "delete /a/{d1} everyone",
        "list /{path=**}/a/{doc} everyone",
    ]);
    expect(h.mutantsOf("a/{uid}").map((m) => m.who)).toEqual([
        "everyone",
        "anonymous",
        "unverified",
        "verified",
        "others",
        "self",
        "everyone",
    ]);
});

const exact: h.Mutant = {
    template: "lists/{lid}/items/{iid}",
    group: false,
    who: "everyone",
    methods: h.METHODS,
};
const group: h.Mutant = { ...exact, group: true };

test("mutate adds one block right under the documents match and changes nothing else", () => {
    const anchor = "match /databases/{database}/documents {";
    const block = "\n    match /{path=**}/items/{doc} {\n      allow list: if true;\n    }";
    const mutated = h.mutate(h.RULES, { ...group, methods: ["list"] });
    expect(mutated).toContain(anchor + block);
    expect(mutated.replace(block, "")).toBe(h.RULES);
    expect(() => h.mutate(h.RULES.replace(anchor, "match /x {"), exact)).toThrow();
    expect(() => h.mutate(`${h.RULES}\n${anchor}`, exact)).toThrow();
});

const others: h.Mutant = { ...exact, template: "users/{uid}", who: "others" };
const self: h.Mutant = { ...others, who: "self" };
const [first, second] = h.CLIENT_NAMES;
const probe = (
    op: h.Op,
    client: h.Client = first,
    path = "lists/list0000000000000001/items/item0000000000000001",
): h.Probe => ({
    client,
    op,
    path,
});
const cases: [string, h.Mutant, h.Probe, h.Outcome][] = [
    ["exact, a document", exact, probe("get"), "allowed"],
    ["exact, a query on the collection", exact, probe("list"), "allowed"],
    ["exact, no collection-group query", exact, probe("group"), "denied"],
    ["group, the collection-group query", group, probe("group"), "allowed"],
    [
        "exact, another collection",
        exact,
        probe("get", first, "lists/list0000000000000001"),
        "denied",
    ],
    ["one client, that client", { ...exact, who: first }, probe("get", first), "allowed"],
    ["one client, another client", { ...exact, who: first }, probe("get", second), "denied"],
    ["list only, a query", { ...exact, methods: ["list"] }, probe("list"), "allowed"],
    ["list only, a get", { ...exact, methods: ["list"] }, probe("get"), "denied"],
    ["create only, an update", { ...exact, methods: ["create"] }, probe("update"), "denied"],
    ["others, another user's document", others, probe("get", "verified", "users/bob"), "allowed"],
    ["others, an unverified caller", others, probe("create", "unverified", "users/bob"), "allowed"],
    [
        "others, the caller's own document",
        others,
        probe("get", "verified", "users/alice"),
        "denied",
    ],
    ["others, a signed-out caller", others, probe("get", "anonymous", "users/bob"), "denied"],
    ["others, a query", others, probe("list", "verified", "users/bob"), "denied"],
    ["self, the caller's own document", self, probe("get", "verified", "users/alice"), "allowed"],
    ["self, an unverified caller", self, probe("delete", "unverified", "users/alice"), "allowed"],
    ["self, another user's document", self, probe("get", "verified", "users/bob"), "denied"],
    ["self, a signed-out caller", self, probe("get", "anonymous", "users/alice"), "denied"],
    ["self, a query", self, probe("list", "verified", "users/alice"), "denied"],
];

test.each(cases)("expected: %s", (_name, mutant, p, want) => {
    expect(h.expected(mutant, p)).toBe(want);
});

test("a collection no probe touches has no killing probe, so the mutant check fails on it", () => {
    const mutants = [...h.mutantsOf("nowhere/{id}"), ...h.methodMutants("nowhere/{id}")];
    expect(mutants.flatMap((m) => h.PROBES.filter((p) => h.expected(m, p) === "allowed"))).toEqual(
        [],
    );
});

test("outcome: allowed, denied for permission-denied only, and any other error thrown", async () => {
    const error = (code: string): Error => Object.assign(new Error(code), { code });
    await expect(h.outcome(Promise.resolve())).resolves.toBe("allowed");
    await expect(h.outcome(Promise.reject(error("permission-denied")))).resolves.toBe("denied");
    await expect(h.outcome(Promise.reject(error("not-found")))).rejects.toThrow("not-found");
    await expect(h.outcome(Promise.reject(new Error("permission-denied")))).rejects.toThrow();
});

// M1-08: a new rule cannot forget signedIn(). The rules below differ only in the statement under test.
const DOCUMENTS = "/databases/{database}/documents";
const SIGNED_IN = "    function signedIn() { return request.auth.token.email_verified == true; }";
const rulesWith = (...blocks: string[]): string =>
    `service cloud.firestore {\n  match ${DOCUMENTS} {\n${[SIGNED_IN, ...blocks].join("\n")}\n  }\n}`;
const at = (path: string, statement: string): string => `    match ${path} { ${statement} }`;

test("withoutSignedIn accepts signedIn() as a conjunct, and no sign-in on the users doc or config/app", () => {
    const rules = rulesWith(
        at("/a/{b}", "allow get: if signedIn();"),
        at("/a/{b}", "allow create: if signedIn()\n && (x || y) && f(z ? 1 : 2);"),
        at("/users/{uid}", "allow get: if isCaller(uid);"),
        at("/config/app", "allow get: if true;"),
    );
    expect(h.withoutSignedIn(rules)).toEqual([]);
});

test.each([
    "allow get: if x;",
    "allow get;",
    "allow get: if x && signedIn();",
    "allow get: if signedIn() || x;",
    "allow get: if signedIn() && x || y;",
    "allow get: if signedIn() && x ? y : z;",
    "allow get: if signedInSoon();",
    "allow get: if signedIn() == false;",
])("withoutSignedIn names %s", (statement) => {
    const rules = rulesWith(at("/a/{b}", statement), at("/users/{uid}/x/{y}", statement));
    expect(h.withoutSignedIn(rules)).toHaveLength(2);
});

test("withoutSignedIn reads nested matches past comments and strings", () => {
    const nested =
        "    // a } and the caller's '\n    match /h/{x} {\n      match /m/{y} { allow get: if y == '}'; }\n    }";
    expect(h.withoutSignedIn(rulesWith(nested))).toEqual([`${DOCUMENTS}/h/{x}/m/{y}: y == ''`]);
});

// S1-01: a signedIn() redefined in a nested match would pass for the global one.
const found = (...at: string[]): string[] => [
    `signedIn() must be declared once, at ${DOCUMENTS}; found: ${at.join(", ") || "none"}`,
];
const weak = "function signedIn() { return request.auth != null; }";

test("withoutSignedIn names a signedIn() not declared exactly once, at the documents level", () => {
    const shadowed = rulesWith(at("/a/{b}", `${weak} allow get: if signedIn() && true;`));
    expect(h.withoutSignedIn(shadowed)).toEqual(found(DOCUMENTS, `${DOCUMENTS}/a/{b}`));
    expect(h.withoutSignedIn(rulesWith(`    ${weak}`))).toEqual(found(DOCUMENTS, DOCUMENTS));
    expect(h.withoutSignedIn(rulesWith().replace(SIGNED_IN, ""))).toEqual(found());
    // S2-01 and R2-04: one declaration, but in a nested match or in the service block.
    const nestedOnly = rulesWith(at("/a/{b}", weak)).replace(SIGNED_IN, "");
    expect(h.withoutSignedIn(nestedOnly)).toEqual(found(`${DOCUMENTS}/a/{b}`));
    const service = rulesWith().replace(SIGNED_IN, "").replace("{\n", `{\n${SIGNED_IN}\n`);
    expect(h.withoutSignedIn(service)).toEqual(found("the service block"));
    const commented = rulesWith(at("/a/{b}", weak.replace(" ", "/**/"))); // R2-03
    expect(h.withoutSignedIn(commented)).toEqual(found(DOCUMENTS, `${DOCUMENTS}/a/{b}`));
    const split = rulesWith(at("/a/{b}", weak.replace(" ", "\n")));
    expect(h.withoutSignedIn(split)).toEqual(found(DOCUMENTS, `${DOCUMENTS}/a/{b}`));
});

// R2-01 to R2-03: an escaped quote in a string, `match` with no space, a comment between keywords.
test.each([
    [
        "an escaped ' in a string",
        at("/a/{b}", "allow get: if signedIn() && f('\\'x'); allow get: if b == 'x';"),
    ],
    [
        'an escaped " in a string',
        at("/a/{b}", 'allow get: if signedIn() && f("\\"x"); allow get: if b == "x";'),
    ],
    ["match with no space", "    match /users/{uid} { match/a/{b} { allow get: if b == ''; } }"],
    ["a comment in allow/**/get", at("/a/{b}", "allow/**/get: if b == '';")],
    ["a CR in a // comment", at("/a/{b}", "// x\r }\n allow get: if b == '';")],
    ["two /* */ comments, one over lines", at("/a/{b}", "/* }\n */ allow get: if b == ''; /* */")],
])("withoutSignedIn reads %s", (_what, block) => {
    expect(h.withoutSignedIn(rulesWith(block))).toEqual([
        expect.stringMatching(/\/a\/\{b\}: b == ''$/),
    ]);
});

// Fail closed: text the rules compiler may read otherwise throws (R2-01 to R3-04).
test.each([
    ["no ; at the end (the allow count)", "    match /a/{b} { allow get: if x }"],
    [
        "no ; then a function",
        `    match /a/{b} { match /c/{d} { allow get: if signedIn() } ${weak} }`,
    ],
    ["a space in a path", "    match /users/{uid} { match /x/ {y} { allow get: if true; } }"],
    ["a match without a path", "    match a/{b} { allow get: if signedIn(); }"],
    ["an open ' string", at("/a/{b}", "allow get: if b == 'x;")],
    ['an open " string', at("/a/{b}", 'allow get: if b == "x;')],
    ["an extra {", at("/a/{b}", "allow get: if signedIn();") + " {"],
    ["an extra }", at("/a/{b}", "allow get: if signedIn(); }")],
    ["no ; and no condition", `    match /a/{b} { match /c/{d} { allow get } ${weak} }`],
])("withoutSignedIn throws on %s", (_what, block) => {
    expect(() => h.withoutSignedIn(rulesWith(block))).toThrow("rules:");
});

// M2-81: a test or hook that calls initializeTestEnvironment itself gets h.SETUP_TIMEOUT, not Jest's 5,000 ms default.
const hook = (body: string, after = ""): string =>
    `beforeAll(async () => {\n    ${body}\n}${after});\n`;
const inTest = (call: string, after = ""): string =>
    `${call}("x", async () => {\n    ${init}\n}${after});\n`;
const init =
    "env = await initializeTestEnvironment({ projectId: h.PROJECT, firestore: { rules: h.RULES } });";
type Found = { call: string; line: number; timed: boolean }[];
type Case = [string, string, Found];
const opener = `async function setup() {\n    ${init}\n}\n`;
const hookAt = (line: number, timed: boolean): Found => [{ call: "beforeAll", line, timed }];

test.each([
    ["the timeout", hook(init, ", h.SETUP_TIMEOUT"), hookAt(1, true)],
    ["no timeout", hook(init), hookAt(1, false)],
    ["Jest's default written out", hook(init, ", 5_000"), hookAt(1, false)],
    ["another constant", hook(init, ", TIMEOUT"), hookAt(1, false)],
    [
        "the timeout in a comment only",
        hook(`${init} // todo: , h.SETUP_TIMEOUT)`),
        hookAt(1, false),
    ],
    ["the timeout in a string only", hook(`${init} log(", h.SETUP_TIMEOUT)");`), hookAt(1, false)],
    [
        "an unmatched ) in a string before the call",
        hook(`const rules = h.RULES.replace('isMember(hid))', 'true)');\n    ${init}`),
        hookAt(1, false),
    ],
    [
        "an unmatched ) in a comment before the call",
        hook(`// step 1) open it\n    ${init}`),
        hookAt(1, false),
    ],
    [
        "a smiley in a string before the call",
        hook(`console.log(':)');\n    ${init}`),
        hookAt(1, false),
    ],
    ["a hook without the call", hook("dbs = h.connect(env);"), []],
    ["the call in a comment only", hook(`// ${init}`), []],
    [
        "a nested hook without it after one with it",
        `${hook(init, ", h.SETUP_TIMEOUT")}describe("d", () => {\n${hook(init)}});\n`,
        [...hookAt(1, true), ...hookAt(5, false)],
    ],
    ["a test without it", inTest("test"), [{ call: "test", line: 1, timed: false }]],
    [
        "a test with it",
        inTest("test", ", h.SETUP_TIMEOUT"),
        [{ call: "test", line: 1, timed: true }],
    ],
    ["an it without it", inTest("it"), [{ call: "it", line: 1, timed: false }]],
    [
        "a test.each without it",
        inTest("test.each([1])"),
        [{ call: "test.each", line: 1, timed: false }],
    ],
    [
        "a test.each with it",
        inTest("test.each([1])", ", h.SETUP_TIMEOUT"),
        [{ call: "test.each", line: 1, timed: true }],
    ],
    // R2-01, R2-02: every test and it form, and every hook.
    ...["it.each([1])", "test.only", "it.only", "test.concurrent", "test.concurrent.each([1])"].map(
        (call): Case => [
            `${call} without it`,
            inTest(call),
            [{ call: call.replace("([1])", ""), line: 1, timed: false }],
        ],
    ),
    [
        "an it.each with it",
        inTest("it.each([1])", ", h.SETUP_TIMEOUT"),
        [{ call: "it.each", line: 1, timed: true }],
    ],
    [
        "a tagged-template it.each without it",
        inTest("it.each`a\n${1}`"),
        [{ call: "it.each", line: 1, timed: false }],
    ],
    ...["beforeEach", "afterAll", "afterEach"].map((call): Case => [
        `${call} without it`,
        hook(init).replace("beforeAll", call),
        [{ call, line: 1, timed: false }],
    ]),
    // S2-01: a namespace import and an aliased import of the call.
    [
        "the call through a namespace import",
        hook(init.replace("initializeTestEnvironment", "rut.initializeTestEnvironment")),
        hookAt(1, false),
    ],
    [
        "the call through an aliased import",
        `import { initializeTestEnvironment as open } from "x";\n${hook(init.replace("initializeTestEnvironment", "open"))}`,
        hookAt(2, false),
    ],
    [
        "another function named like an alias",
        hook(init.replace("initializeTestEnvironment", "open")),
        [],
    ],
    // S3-01: a callback passed by name, or a helper the callback calls, in the same file.
    ["a function declaration as the callback", `${opener}beforeAll(setup);\n`, hookAt(4, false)],
    [
        "a const arrow as the callback",
        `${opener.replace("async function setup()", "const setup = async () =>")}beforeAll(setup);\n`,
        hookAt(4, false),
    ],
    [
        "a named callback with the timeout",
        `${opener}beforeAll(setup, h.SETUP_TIMEOUT);\n`,
        hookAt(4, true),
    ],
    ["a named callback that does not open one", "function seed() {}\nbeforeEach(seed);\n", []],
    [
        "a same-file helper the callback calls",
        `${opener}${hook("await setup();")}`,
        hookAt(4, false),
    ],
    ["a helper that calls itself", `function a(): void {\n    a();\n}\n${hook("a();")}`, []],
    // Fail closed: a callback the check cannot follow must carry the timeout.
    ["an imported callback", 'import { setup } from "./x";\nbeforeAll(setup);\n', hookAt(2, false)],
    [
        "an imported callback with it",
        'import { setup } from "./x";\nbeforeAll(setup, h.SETUP_TIMEOUT);\n',
        hookAt(2, true),
    ],
    ["a callback made by a call", "beforeAll(make());\n", hookAt(1, false)],
    // S3-02: fit runs like it.only.
    ["fit without it", inTest("fit"), [{ call: "fit", line: 1, timed: false }]],
    // R4-01: each part of the following has a case (each fails under its mutant of hooks.ts).
    [
        "(a) two hooks passing one helper, the second untimed",
        `${opener}beforeAll(setup, h.SETUP_TIMEOUT);\ndescribe("d", () => {\n    beforeAll(setup);\n});\n`,
        [...hookAt(4, true), ...hookAt(6, false)],
    ],
    [
        "(b) two hooks calling one helper, the second untimed",
        `${opener}${hook("await setup();", ", h.SETUP_TIMEOUT")}describe("d", () => {\n${hook("await setup();")}});\n`,
        [...hookAt(4, true), ...hookAt(8, false)],
    ],
    [
        "(c) a const function-expression helper",
        `${opener.replace("async function setup()", "const setup = async function ()")}${hook("await setup();")}`,
        hookAt(4, false),
    ],
    [
        "(d) a helper declared inside a describe",
        `describe("d", () => {\n${opener}${hook("await setup();")}});\n`,
        hookAt(5, false),
    ],
    [
        "(e) a const arrow callback that opens nothing",
        "const seed = () => {};\nbeforeEach(seed);\n",
        [],
    ],
    [
        "(f) an inline function-expression callback that opens nothing",
        "afterAll(async function () {\n    await env.cleanup();\n});\n",
        [],
    ],
])("setupCalls reads %s", (_what, source, want) => {
    expect(setupCalls(source)).toEqual(want);
});

test("setupCalls throws on source it cannot parse", () => {
    expect(() => setupCalls(`beforeAll(async () => {\n    ${init}\n`)).toThrow("hooks:");
});

test("every test file's hook, test or it whose callback calls initializeTestEnvironment, or that the check cannot follow, gets h.SETUP_TIMEOUT", () => {
    // R1-02: the constant itself stays above Jest's 5,000 ms default.
    expect(h.SETUP_TIMEOUT).toBeGreaterThan(5_000);
    const files = fs.readdirSync(__dirname).filter((f) => f.endsWith(".test.ts"));
    const calls = files.flatMap((f) =>
        setupCalls(fs.readFileSync(path.join(__dirname, f), "utf8")).map((x) => ({ ...x, f })),
    );
    // Not vacuous: the 18 suites that open their environment in beforeAll (M2-81) are all read.
    const hooked = calls.filter((x) => x.call === "beforeAll").map((x) => x.f);
    expect(new Set(hooked).size).toBeGreaterThanOrEqual(18);
    expect(calls.filter((x) => !x.timed).map((x) => `${x.f}:${String(x.line)}`)).toEqual([]);
});
