// The reference model of PLAN section 3.1 (M1-06, P17): who may read and write what, written from
// the PLAN rows, not from firestore.rules, so that fuzz.test.ts can compare the two on random
// cases. ROWS has a row for each allow statement of the rules (fuzz.test.ts checks it). That check
// cannot see a new path of an existing allow statement (M1-11's Leave, a member delete), and the
// random cases may miss one: each path gets a template in fuzz.ts.

import { createHash } from "node:crypto";

export const NOW = Symbol("request.time"); // FieldValue.serverTimestamp() in a write
export const T0 = new Date(0); // every stored timestamp, never request.time
type Entry = string | number | boolean | null; // of a list; the SDK takes no request time in one
// The one map a document holds, the places of a list's order (M2-270.2); sdk() in fuzz.ts unwraps it.
export class Places {
    constructor(readonly of: Readonly<Record<string, string>>) {}
    toString(): string {
        return JSON.stringify(this.of);
    }
}
// The fields of an item in before and after of a log's entry (M3-08.1.1), unwrapped the same way.
export class Fields {
    constructor(readonly of: Doc) {}
    toString = (): string => JSON.stringify(this.of);
}
export type Value = Entry | Date | typeof NOW | readonly Entry[] | Places | Fields;
export type Doc = Readonly<Record<string, Value>>;
export type World = ReadonlyMap<string, Doc>;
export type Caller = {
    readonly uid: string;
    readonly auth: "anonymous" | "unverified" | "verified";
};
export type Write = { op: "set" | "update" | "delete"; path: string; data: Doc };
// A list query's equality filters are `where` (an invite list must fix householdId, #280), `from` the start
// of its range on since (a list's logs, M3-08) or on at (a log's entries, M3-08.1).
export type Request =
    | { op: "get" | "list"; path: string; where?: Doc; from?: Date }
    | { op: "commit"; writes: Write[] };
type Method = "get" | "list" | "create" | "update" | "delete";

// What a row sees: the caller, the world before the request (get, exists) and after it (getAfter,
// existsAfter), the document before (resource) and after (request.resource; {} after a delete).
type Ctx = {
    uid: string;
    authed: boolean;
    signedIn: boolean;
    before: World;
    after: World;
    where: Doc;
    from: Date | undefined;
};
type At = Ctx & { old: Doc | undefined; doc: Doc }; // a row's view of one document
type Row = (x: At, ...ids: string[]) => boolean;

// countedInvite of an invite's code (PLAN 3.1 Create invite, the invite cap): the upper-case hex
// SHA-256, as hashing.sha256(code).toHexString() in the rules; the rules tests share it (M2-15).
export const countedInvite = (code: string): string =>
    createHash("sha256").update(code).digest("hex").toUpperCase();

export const user = (uid: string): string => `users/${uid}`;
export const household = (hid: string): string => `households/${hid}`;
export const member = (hid: string, uid: string): string => `households/${hid}/members/${uid}`;
export const marker = (hid: string, uid: string): string => `households/${hid}/removed/${uid}`;

// P4: 1-50 code points and not blank (M1-90): a code point is blank when it is U+0000 to U+0020,
// what Firestore's trim() strips, or Unicode White_Space; a name is blank when all of them are.
const blank = (c: string): boolean =>
    (c.codePointAt(0) ?? 0) <= 0x20 || /^\p{White_Space}$/u.test(c);
// L1 (M2 plan): a list name the same, up to 80 code points.
export function validName(v: Value | undefined, max = 50): boolean {
    const points = typeof v === "string" ? Array.from(v) : [];
    return points.length <= max && points.some((c) => !blank(c));
}

const keysAre = (d: Doc, keys: string[]): boolean =>
    Object.keys(d).length === keys.length && keys.every((k) => k in d);
// An update changes no key but `keys` (diff().affectedKeys(), P4).
const only = (old: Doc | undefined, doc: Doc, keys: string[]): boolean =>
    [...Object.keys(old ?? {}), ...Object.keys(doc)].every(
        (k) => keys.includes(k) || old?.[k] === doc[k],
    );
const isMember = (w: World, hid: string, uid: string): boolean => w.has(member(hid, uid));
const live = (w: World, hid: string): boolean => w.get(household(hid))?.deleted === false;
const tombstone = (w: World, hid: string): boolean => w.get(household(hid))?.deleted === true;
// PLAN 3.1 Reads: a member of the live household, M(uid) and LIVE.
const reader = (x: Ctx, hid: string): boolean =>
    x.signedIn && live(x.before, hid) && isMember(x.before, hid, x.uid);
// Delete household (M1-95): the owner's cleanup reads and deletes under the tombstone, O(uid).
const cleanup = (x: Ctx, hid: string): boolean => {
    const home = x.before.get(household(hid));
    return x.signedIn && home?.deleted === true && home.ownerUid === x.uid;
};
// The owner of the live household, O(uid) and LIVE (M1-11: Remove member and the markers).
const owns = (x: Ctx, hid: string): boolean => {
    const home = x.before.get(household(hid));
    return x.signedIn && home?.deleted === false && home.ownerUid === x.uid;
};
const marks = (x: Ctx, hid: string): boolean => owns(x, hid) || cleanup(x, hid);
// Remove member's marker (M1-11): by the owner of the live household, removedAt the request time,
// for a member before the request whose member doc is gone after it.
const writesMarker = (x: Ctx & { doc: Doc }, hid: string, uid: string): boolean =>
    owns(x, hid) &&
    x.doc.removedAt === NOW &&
    isMember(x.before, hid, uid) &&
    !isMember(x.after, hid, uid);

// householdId (P5): unchanged; set (null -> hid) with the caller's member doc in a live household
// after the request; cleared (hid -> null) once that member doc is gone after it; never hid1 -> hid2.
function moves(x: Ctx, from: Value | undefined, to: Value | undefined): boolean {
    const joins = typeof to === "string" && isMember(x.after, to, x.uid) && live(x.after, to);
    if (from === to || (from === null && joins)) return true;
    return typeof from === "string" && to === null && !isMember(x.after, from, x.uid);
}

// M2-197 (M2.md N1): a list of at most 500 auto-ids.
const listIds = (v: Value | undefined): boolean =>
    v instanceof Array &&
    v.length <= 500 &&
    v.every((id) => typeof id === "string" && /^[A-Za-z0-9]{20}$/.test(id));

// The users doc (P5, P9): householdId, always, name, optional, a valid name when there, and
// pinned (M2-197) and archived (M2-199), each optional, list ids when there.
const USER_KEYS = ["householdId", "name", "pinned", "archived"];
const userDoc = (d: Doc): boolean =>
    keysAre(
        d,
        USER_KEYS.filter((k) => k === "householdId" || k in d),
    ) &&
    (!("name" in d) || validName(d.name)) &&
    ["pinned", "archived"].every((k) => !(k in d) || listIds(d[k]));

// The one-household check of a member create: the caller's users doc holds null before the request
// and `hid` after it.
function oneHousehold(x: Ctx, hid: string): boolean {
    const users = [x.before, x.after].map((w) => w.get(user(x.uid))?.householdId);
    return users[0] === null && users[1] === hid;
}

// The owner's member doc of Create household: the caller's own (P1), role owner, the keys (P4),
// joined now, in a household that does not exist before the request and names the caller as owner
// after it, with the one-household check.
function createsOwner(x: Ctx, d: Doc, hid: string, uid: string): boolean {
    const shape = keysAre(d, ["role", "displayName", "joinedAt"]) && validName(d.displayName);
    const owner = uid === x.uid && d.role === "owner" && d.joinedAt === NOW;
    const created =
        !x.before.has(household(hid)) && x.after.get(household(hid))?.ownerUid === x.uid;
    return x.signedIn && shape && owner && created && oneHousehold(x, hid);
}

// The joiner's member doc of Join: the caller's own (P1) and no member doc before the request,
// role member, joined now, the keys with viaInvite (P4), the code of an invite before the request
// that points at this live household, has not expired, whose creator is still a member and which
// the request deletes (single use), with the one-household check.
function joins(x: Ctx, d: Doc, hid: string, uid: string): boolean {
    const keys = ["role", "displayName", "joinedAt", "viaInvite"];
    const shape = keysAre(d, keys) && validName(d.displayName);
    const own = uid === x.uid && !isMember(x.before, hid, uid);
    const values = own && d.role === "member" && d.joinedAt === NOW;
    const code = `invites/${String(d.viaInvite)}`;
    const invite = typeof d.viaInvite === "string" ? x.before.get(code) : undefined;
    const exp = invite?.expiresAt;
    const valid =
        invite?.householdId === hid &&
        exp instanceof Date &&
        exp.getTime() > Date.now() &&
        isMember(x.before, hid, String(invite.createdBy)) &&
        !x.after.has(code);
    return x.signedIn && shape && values && valid && live(x.before, hid) && oneHousehold(x, hid);
}

// Transfer ownership, the household update: the owner (O(uid), never M(uid)) of the live household
// changes only ownerUid, to a member before and after the request, after which the old owner's role
// is member and the new owner's owner; it may also empty createdBy (M2-346).
function transfers(x: Ctx, old: Doc | undefined, d: Doc, hid: string): boolean {
    const to = d.ownerUid;
    const keys = d.createdBy === null ? ["ownerUid", "createdBy"] : ["ownerUid"];
    if (typeof to !== "string" || !only(old, d, keys)) return false;
    const role = (uid: string): Value | undefined => x.after.get(member(hid, uid))?.role;
    const owner = x.signedIn && old?.deleted === false && old.ownerUid === x.uid;
    const roles = role(x.uid) === "member" && role(to) === "owner";
    const members = isMember(x.before, hid, to) && isMember(x.after, hid, to);
    return owner && members && roles && countStaysWhole(old, d);
}

// The invite count in the owner's two updates (M2-325): a whole one stays whole, as only() takes -0
// for 0; a double stored before may stay.
const countStaysWhole = (old: Doc | undefined, d: Doc): boolean =>
    whole(d.invitesInWindow) || !whole(old?.invitesInWindow);

// The invite cap (M2-15, PLAN 3.1 Create invite): a member of the live household counts an invite,
// +1 in the live window to at most 20, or a new window now once the window has ended or without
// one; countedInvite a new hash (64 upper-case hex characters); nothing else changes.
function countsInvite(x: Ctx, old: Doc | undefined, d: Doc, hid: string): boolean {
    const [start, count, next] = [old?.inviteWindow, old?.invitesInWindow, d.invitesInWindow];
    const hash = typeof d.countedInvite === "string" && /^[0-9A-F]{64}$/.test(d.countedInvite);
    const counted = hash && d.countedInvite !== old?.countedInvite;
    const open = start instanceof Date && Date.now() < start.getTime() + 86_400_000;
    const keys = ["invitesInWindow", "countedInvite"];
    const plusOne = open && typeof count === "number" && next === count + 1 && count < 20;
    const fresh = (start === undefined || (start instanceof Date && !open)) && next === 1;
    const shape =
        (plusOne && only(old, d, keys)) ||
        (fresh && d.inviteWindow === NOW && only(old, d, ["inviteWindow", ...keys]));
    const member = x.signedIn && old?.deleted === false && isMember(x.before, hid, x.uid);
    return member && counted && shape;
}

// Create invite: a member of the live household as createdBy, now, the household's name (P2), an
// expiry within 7 days, a code of that household and a 22-character secret (P3, #243), the keys (P4);
// and (M2-15.1) the household counted in the same request, one of countsInvite's two shapes from
// before to after it, its countedInvite the hash of this code, so one count admits one invite.
function createsInvite(x: Ctx, d: Doc, code: string): boolean {
    const hid = String(d.householdId);
    const keys = keysAre(d, [
        "householdId",
        "householdName",
        "createdBy",
        "createdAt",
        "expiresAt",
    ]);
    const id =
        /^[A-Za-z0-9]{20}_[A-Za-z0-9_-]{22}$/.test(code) && code.split("_")[0] === d.householdId;
    const exp = d.expiresAt;
    const week =
        exp === NOW || (exp instanceof Date && exp.getTime() <= Date.now() + 7 * 86_400_000);
    const values = d.createdBy === x.uid && d.createdAt === NOW && week;
    const home = x.before.get(household(hid));
    const own =
        live(x.before, hid) && d.householdName === home?.name && isMember(x.before, hid, x.uid);
    const after = x.after.get(household(hid)) ?? {};
    const counted =
        countsInvite(x, home, after, hid) && after.countedInvite === countedInvite(code);
    return x.signedIn && keys && id && values && own && counted;
}

// A whole number, as `is int` in the rules: the SDK sends -0 and an unsafe integer as a double.
const whole = (v: Value | undefined): boolean => Number.isSafeInteger(v) && !Object.is(v, -0);
// The ints of a list after every write (listInts in the rules).
const listInts = (d: Doc): boolean =>
    whole(d.itemCount) && whole(d.haveCount) && whole(d.schemaVersion);

// A list's household, as the caller sees it: M(uid) and LIVE of a stored or queried sharedWith.
const shares = (x: Ctx, hid: Value | undefined): boolean =>
    typeof hid === "string" && isMember(x.before, hid, x.uid) && live(x.before, hid);

// Create list (L3): an auto-id (P3), the nine keys (P4), a kind, a list name (L1), the caller as
// creator, private, a whole-number schemaVersion, created and changed now, counts 0.
export const LIST_KEYS = [
    "kind",
    "name",
    "createdBy",
    "sharedWith",
    "schemaVersion",
    "createdAt",
    "updatedAt",
    "itemCount",
    "haveCount",
];
function createsList(x: Ctx, d: Doc, lid: string): boolean {
    const keys = keysAre(d, LIST_KEYS);
    const kind = d.kind === "PLAIN" || d.kind === "COLLECTION";
    const own = d.createdBy === x.uid && d.sharedWith === null;
    const values = kind && validName(d.name, 80) && listInts(d);
    const fresh = d.createdAt === NOW && d.updatedAt === NOW;
    const counts = d.itemCount === 0 && d.haveCount === 0;
    const id = /^[A-Za-z0-9]{20}$/.test(lid);
    return x.signedIn && id && keys && values && own && fresh && counts;
}

// A list being deleted (M2-11, L4): its deleting flag is true.
const deleting = (list: Doc | undefined): boolean => list?.deleting === true;
// Items follow their list (M2-09): its creator, or a member of its live sharedWith household.
const followsList = (x: Ctx, list: Doc | undefined): boolean =>
    x.signedIn && !!list && (list.createdBy === x.uid || shares(x, list.sharedWith));
const follows = (x: Ctx, lid: string): boolean => followsList(x, x.before.get(`lists/${lid}`));
export const order = (lid: string): string => `lists/${lid}/order/hand`;
// The start of My order (M2-270.2, M2.md K8, K14): the three keys (P4): start, at most 2,000 item ids of 20
// letters or digits in one text; startedAt now; no places; on a list in My order after the request.
function startsOrder(x: At, lid: string): boolean {
    const { start, startedAt, placed } = x.doc;
    const ids = typeof start === "string" && /^([A-Za-z0-9]{20}){0,2000}$/.test(start);
    const none = placed instanceof Places && Object.keys(placed.of).length === 0;
    const list = x.after.get(`lists/${lid}`);
    const hand = list?.sort === "HAND" && !deleting(list) && followsList(x, list);
    const keys = keysAre(x.doc, ["start", "startedAt", "placed"]);
    return keys && ids && startedAt === NOW && none && hand;
}
// The places after a move (M2-270.2.1, M2.md K1, K14): at most 4,000, each 1-50 letters or digits and no 0 at
// the end, under an item id. (The rules also take true as a place; no case here writes one.)
function validPlaces(placed: Value | undefined): boolean {
    const places = placed instanceof Places ? Object.entries(placed.of) : undefined;
    const valid = ([iid, place]: [string, string]): boolean =>
        /^[A-Za-z0-9]{20}$/.test(iid) && /^[0-9A-Za-z]{0,49}[1-9A-Za-z]$/.test(place);
    return !!places && places.length <= 4000 && places.every(valid);
}
// Find a list's logs (M3-08, H10): by whoever follows it those not older than the list, `since` the log's or
// the query's start; so not another's that was left behind under the id of a deleted list.
function seesLogs(x: Ctx, lid: string, since: Value | undefined): boolean {
    const made = x.before.get(`lists/${lid}`)?.createdAt;
    const times = since instanceof Date && made instanceof Date;
    return follows(x, lid) && times && since.getTime() >= made.getTime();
}
// What a caller who follows the list may see of its history: its creator from createdAt on, others from historyFrom.
function seesFrom(x: Ctx, lid: string, at: Value | undefined): boolean {
    const list = x.before.get(`lists/${lid}`);
    const start = list?.createdBy === x.uid ? list.createdAt : list?.historyFrom;
    const late = at instanceof Date && start instanceof Date && at.getTime() >= start.getTime();
    return follows(x, lid) && late;
}
// Read the entries of a log (M3-08.1, H10): one's own open log whole, on its document alone; any other as seesFrom,
// `at` the entry's or the query's start.
function readsEntry(x: Ctx, lid: string, log: string, at: Value | undefined): boolean {
    const mine = x.before.get(`lists/${lid}/history/${log}`)?.uid === x.uid;
    return x.signedIn && (mine || seesFrom(x, lid, at));
}
// Delete an entry or a log (M3-09.1, H11): only with its list, and only what seesFrom allows, or one that is gone.
const clears = (x: At, lid: string, time: string): boolean =>
    deleting(x.before.get(`lists/${lid}`)) &&
    (x.old ? seesFrom(x, lid, x.old[time]) : follows(x, lid));
// Make a log (M3-08, H7, H8): an id of 20 letters or digits, the caller's uid and the request time alone, by
// whoever follows the list, which has a history and is not deleting.
function makesLog(x: At, lid: string, log: string): boolean {
    const list = x.before.get(`lists/${lid}`);
    const mine = keysAre(x.doc, ["uid", "since"]) && x.doc.uid === x.uid && x.doc.since === NOW;
    const open = !!list && "historyFrom" in list && !deleting(list);
    return /^[A-Za-z0-9]{20}$/.test(log) && mine && open && follows(x, lid);
}
export const ITEM_KEYS = ["name", "have", "createdBy", "createdAt", "updatedAt", "updatedBy"];
export const YEARS = ["releaseYear", "reReleaseYear"];
// A year (OQ-6, OQ-19): a whole number from 1900 to the request's year + 50.
const year = (v: Value | undefined): boolean =>
    whole(v) && Number(v) >= 1900 && Number(v) <= new Date().getUTCFullYear() + 50;
// An item after a write (M2-09): a name of 1-200 code points (L1), have a bool, written now by the
// caller, its years only in a COLLECTION list, by someone who follows the list; never while the
// list is deleting (M2-11).
function writesItem(x: Ctx, d: Doc, lid: string): boolean {
    const list = x.before.get(`lists/${lid}`);
    const years = YEARS.every((k) => !(k in d) || (list?.kind === "COLLECTION" && year(d[k])));
    const values = validName(d.name, 200) && typeof d.have === "boolean";
    const by = d.updatedAt === NOW && d.updatedBy === x.uid;
    return values && by && years && !deleting(list) && follows(x, lid);
}
// before or after of an entry (M3-08.1.1): a name, have and years as on an item, no other key; `whole` (an add's or a
// removal's) all but the years, and createdAt.
const time = (v: Value | undefined): boolean => v === NOW || v instanceof Date;
function itemFields(v: Value | undefined, whole: boolean): boolean {
    if (!(v instanceof Fields)) return false;
    const [d, all] = [v.of, whole ? ["name", "have", "createdAt"] : []];
    const keys = all.every((k) => k in d) && (!whole || time(d.createdAt));
    const known = Object.keys(d).every((k) => ["name", "have", ...YEARS, ...all].includes(k));
    const name = !("name" in d) || validName(d.name, 200);
    const have = !("have" in d) || typeof d.have === "boolean";
    return keys && known && name && have && YEARS.every((k) => !(k in d) || year(d[k]));
}
// An entry of the list's name (M3-19, H12): item null, before and after a list name alone, in the batch that renames it.
const namesList = (v: Value | undefined): boolean =>
    v instanceof Fields && keysAre(v.of, ["name"]) && validName(v.of.name, 80);
function renamed(x: Ctx, lid: string, name: Value | undefined): boolean {
    const [old, list] = [x.before.get(`lists/${lid}`), x.after.get(`lists/${lid}`)];
    const now = list?.updatedAt === NOW && list.name === name;
    return !!list && now && only(old, list, ["name", "updatedAt"]);
}
// The entry of a move in My order (M3-25.1, M2.md K16): the mark, no base, and before and after with a place alone, or
// empty; after as the order document has the item once the request is done.
const MOVE = ["item", "before", "after", "at", "base", "name", "move", "undoes", "redoes"];
const PLACE = /^[0-9A-Za-z]{0,49}[1-9A-Za-z]$/;
const placeAlone = (v: Value | undefined): boolean =>
    v instanceof Fields &&
    Object.entries(v.of).every(([k, p]) => k === "place" && typeof p === "string" && PLACE.test(p));
function movesItem(x: At, lid: string): boolean {
    const { item, before, after, base, move } = x.doc;
    const placed = x.after.get(order(lid))?.placed;
    const id = typeof item === "string" && /^[A-Za-z0-9]{20}$/.test(item);
    const types = move === true && base === null && placeAlone(before) && placeAlone(after);
    if (!id || !(placed instanceof Places && after instanceof Fields)) return false;
    return types && placed.of[item] === after.of.place;
}
// Write an entry (M3-08.1.1, H7 to H9, H18), one line each: its id and keys; its types; name, only where neither
// before nor after tells it; the step it names, in the same log, a Redo one that is itself an Undo or Redo
// (M3-08.1.1.1, H2, H5); step, late only of an Undo (M3-08.1.2, H5), and mine; the caller's log that counts, on a list
// with a history; the item, changed by it. One of a move (M3-25.1): movesItem in place of its types and its item.
const ENTRY = ["item", "before", "after", "at", "base", "name", "undoes", "redoes", "step", "mine"];
function writesEntry(x: At, lid: string, log: string, cid: string): boolean {
    const [d, path] = [x.doc, `lists/${lid}/history/${log}`];
    const { item, before, after, step, mine } = d;
    const [ofList, ofMove] = [item === null, "move" in d];
    const known = ofMove ? MOVE : ENTRY;
    const edit = before !== null && after !== null;
    const next = after instanceof Fields ? after.of : {};
    const keys = /^[A-Za-z0-9]{20}$/.test(cid) && Object.keys(d).every((k) => known.includes(k));
    const id = typeof item === "string" && /^[^/]{1,1500}$/.test(item);
    const whole = itemFields(before === null ? after : before, true);
    const fields = edit ? itemFields(before, false) && itemFields(after, false) : whole;
    const names = namesList(before) && namesList(after);
    const valid = ofMove ? movesItem(x, lid) : ofList ? names : id && fields;
    const types = valid && d.at === NOW && (d.base === null || time(d.base));
    const nameless = edit && !ofList && !("name" in next);
    const named = nameless ? validName(d.name, 200) : !("name" in d);
    const backs = ["undoes", "redoes"].filter((k) => k in d);
    const to = d[backs[0] ?? ""];
    const prior = typeof to === "string" && x.before.get(`${path}/changes/${to}`);
    const back = !!prior && ("undoes" in d || "undoes" in prior || "redoes" in prior);
    const steps = backs.length === 0 ? !("step" in d) : backs.length === 1 && back;
    const half = step === "other" || step === "before" || (step === "late" && "undoes" in d);
    const marks = (half || !("step" in d)) && (!("mine" in d) || (mine === true && after === null));
    const [list, own] = [x.before.get(`lists/${lid}`), x.before.get(path)];
    const since = (v?: Value): boolean =>
        v instanceof Date && own?.since instanceof Date && own.since.getTime() >= v.getTime();
    const home = member(String(list?.sharedWith), x.uid);
    const joined = shares(x, list?.sharedWith) && since(x.before.get(home)?.joinedAt);
    const mineOrLate = list?.createdBy === x.uid || (joined && since(list?.historyFrom));
    const open = !!list && "historyFrom" in list && !deleting(list) && own?.uid === x.uid;
    const left = x.after.get(`lists/${lid}/items/${String(item)}`);
    const same = Object.keys(next).every((k) => left?.[k] === next[k]);
    const gone = before instanceof Fields ? Object.keys(before.of).filter((k) => !(k in next)) : [];
    const changed = left?.updatedAt === NOW && same;
    const itemHolds = after === null ? !left : changed && !gone.some((k) => k in left);
    const holds = ofMove || (ofList ? renamed(x, lid, next.name) : itemHolds);
    return x.signedIn && keys && types && named && steps && marks && open && mineOrLate && holds;
}
// A count as the rules add it: anything but a number (a missing field, the request time) fails.
const num = (v: Value | undefined): number => (typeof v === "number" ? v : NaN);
// The count of an item write (M2-10, L2): the list after the request names the item as countedItem
// and its counts moved by `items` and `haves` from before it.
function counts(x: Ctx, lid: string, iid: string, items: number, haves: number): boolean {
    const [list, after] = [x.before.get(`lists/${lid}`), x.after.get(`lists/${lid}`)];
    const moved = (k: string, by: number): boolean => after?.[k] === num(list?.[k]) + by;
    return after?.countedItem === iid && moved("itemCount", items) && moved("haveCount", haves);
}
// Close a log (M3-09, H9): only its uid goes and until comes, now: one's own, on its document alone; another's by
// whoever follows the list once its writer is a former member, on a private list anyone but its creator.
function closesLog(x: At, lid: string): boolean {
    const shape = only(x.old, x.doc, ["uid", "until"]) && x.doc.uid === null && x.doc.until === NOW;
    const left = follows(x, lid) && former(x, x.old?.uid, x.before.get(`lists/${lid}`));
    return x.signedIn && shape && (x.old?.uid === x.uid || left);
}
// The adder of a create (M2-12, L5, PLAN 3.2 Undo): the caller, null, the list's creator, or a uid
// with a member doc in the list's sharedWith household.
function addedBy(x: Ctx, uid: Value | undefined, lid: string): boolean {
    const list = x.before.get(`lists/${lid}`);
    const hid = list?.sharedWith;
    const member =
        typeof uid === "string" && typeof hid === "string" && isMember(x.before, hid, uid);
    return uid === x.uid || uid === null || uid === list?.createdBy || member;
}
// Create item: an auto-id (P3, #996), the six keys and the optional years (P4), an adder of
// addedBy, createdAt at or before the request time (OQ-37); counted, to at most 2,000 items (L8).
function createsItem(x: Ctx, d: Doc, lid: string, iid: string): boolean {
    const id = /^[A-Za-z0-9]{20}$/.test(iid);
    const shape = keysAre(d, [...ITEM_KEYS, ...YEARS.filter((k) => k in d)]);
    const at = d.createdAt;
    const past = at === NOW || (at instanceof Date && at.getTime() <= Date.now());
    const counted = counts(x, lid, iid, 1, d.have === true ? 1 : 0);
    const cap = num(x.after.get(`lists/${lid}`)?.itemCount) <= 2000;
    const adder = addedBy(x, d.createdBy, lid);
    return id && shape && adder && past && writesItem(x, d, lid) && counted && cap;
}
// A former member's uid (M2-13, Q1 A, L6): a string that is neither the list's creator nor has a
// member doc in its sharedWith household; on a private list any but the creator's. A missing list
// key fails, as its read does in the rules, and so does an empty uid on a shared list (no member
// doc path).
function former(x: At, uid: Value | undefined, list: Doc | undefined): boolean {
    if (!list || !("createdBy" in list && "sharedWith" in list)) return false;
    const hid = list.sharedWith;
    const member = hid !== null && isMember(x.before, String(hid), String(uid));
    const notMember = hid === null || (uid !== "" && !member);
    return typeof uid === "string" && uid !== list.createdBy && notMember;
}
// The anonymise (M2-12, M2-13, L6, AUTH-04): only createdBy and updatedBy change, each kept, or
// set to null from the caller's own uid or a former member's (a missing one fails, as its read
// does in the rules), by someone who follows the list, never while it is deleting; a whole year
// stays whole (M2-308), as only() takes -0 for 0.
function anonymises(x: At, lid: string): boolean {
    const list = x.before.get(`lists/${lid}`);
    const nulls = (k: string): boolean =>
        !!x.old &&
        k in x.old &&
        k in x.doc &&
        (x.doc[k] === x.old[k] ||
            (x.doc[k] === null && (x.old[k] === x.uid || former(x, x.old[k], list))));
    const keys = only(x.old, x.doc, ["createdBy", "updatedBy"]);
    const years = YEARS.every((k) => whole(x.doc[k]) || !whole(x.old?.[k]));
    const uids = nulls("createdBy") && nulls("updatedBy");
    return keys && years && uids && !deleting(list) && follows(x, lid);
}
// The list's counter write (M2-10, Update list shape 3): the item countedItem names changes in the
// request, created (itemCount +1, haveCount +1 when it is had), deleted (the same down, for the
// stored item) or flipped (haveCount +1 or -1 alone); a get of a missing document or field fails.
function countsChange(x: At, lid: string): boolean {
    const path = `lists/${lid}/items/${String(x.doc.countedItem)}`;
    const [b, a] = [x.before.get(path), x.after.get(path)];
    const by = (k: string): number => num(x.doc[k]) - num(x.old?.[k]);
    const had = (d: Doc | undefined): number => (d?.have === true ? 1 : 0);
    const [items, haves] = [by("itemCount"), by("haveCount")];
    if (items === 1) return !b && !!a && "have" in a && haves === had(a);
    if (items === -1) return !!b && !a && "have" in b && haves === -had(b);
    const flip = !!a && !!b && "have" in a && "have" in b && Math.abs(haves) === 1;
    return items === 0 && flip && b.have === haves < 0 && a.have === haves > 0;
}

export const ROWS: Readonly<Record<string, Partial<Record<Method, Row>>>> = {
    // Only that user, verified or not (AUTH-06, HH-03); created holding no household; deleted only
    // holding none, or when there is no doc (M1-08's rule, not in PLAN 3.1 yet: a repeated delete).
    "users/{uid}": {
        get: (x, uid) => x.authed && x.uid === uid,
        create: (x, uid) =>
            x.authed && x.uid === uid && userDoc(x.doc) && x.doc.householdId === null,
        update: (x, uid) => {
            const keys = userDoc(x.doc) && only(x.old, x.doc, USER_KEYS);
            return (
                x.authed && x.uid === uid && keys && moves(x, x.old?.householdId, x.doc.householdId)
            );
        },
        delete: (x, uid) => x.authed && x.uid === uid && (!x.old || x.old.householdId === null),
    },
    "households/{hid}": {
        // A member's read of the live household, or the tombstone read: the caller's householdId
        // points at it.
        get: (x, hid) =>
            reader(x, hid) ||
            (x.signedIn &&
                x.old?.deleted === true &&
                x.before.get(user(x.uid))?.householdId === hid),
        // Create household: an auto-id (P3), the five keys and a name (P4), the caller as creator and
        // owner, not deleted, the caller's member doc after the request.
        create: (x, hid) => {
            const d = x.doc;
            const shape = keysAre(d, ["name", "createdBy", "createdAt", "ownerUid", "deleted"]);
            const values = validName(d.name) && d.createdAt === NOW && d.deleted === false;
            const own =
                d.createdBy === x.uid && d.ownerUid === x.uid && isMember(x.after, hid, x.uid);
            return x.signedIn && /^[A-Za-z0-9]{20}$/.test(hid) && shape && values && own;
        },
        // Transfer ownership, or the soft delete (M1-95): the owner of the live household sets
        // deleted, clears the name (#205) and leaves createdBy null (Q1 A, M2-16), nothing else; or
        // a member counts an invite (M2-15).
        update: (x, hid) => {
            const owner = x.signedIn && x.old?.deleted === false && x.old.ownerUid === x.uid;
            const soft = x.doc.deleted === true && x.doc.name === "" && x.doc.createdBy === null;
            const keys = ["deleted", "name", "createdBy"];
            const softDelete =
                owner && soft && only(x.old, x.doc, keys) && countStaysWhole(x.old, x.doc);
            return (
                softDelete || transfers(x, x.old, x.doc, hid) || countsInvite(x, x.old, x.doc, hid)
            );
        },
    },
    "households/{hid}/members/{uid}": {
        // The caller's own member path in any household (it may not exist), a member's read, or
        // the owner's cleanup.
        get: (x, hid, uid) => (x.signedIn && uid === x.uid) || reader(x, hid) || cleanup(x, hid),
        list: (x, hid) => reader(x, hid) || cleanup(x, hid),
        create: (x, hid, uid) => createsOwner(x, x.doc, hid, uid) || joins(x, x.doc, hid, uid),
        // While the household is live: the caller's own displayName (P4), or, by the owner before
        // the request, the role ownerUid gives the doc after it (Transfer ownership).
        update: (x, hid, uid) => {
            const home = x.before.get(household(hid));
            const role = x.after.get(household(hid))?.ownerUid === uid ? "owner" : "member";
            const name =
                uid === x.uid &&
                only(x.old, x.doc, ["displayName"]) &&
                validName(x.doc.displayName);
            const transfer =
                home?.ownerUid === x.uid && only(x.old, x.doc, ["role"]) && x.doc.role === role;
            return x.signedIn && home?.deleted === false && (name || transfer);
        },
        // Leave (M1-11): a member who is not the owner deletes their own member doc while the
        // household is live. Under a tombstone (M1-95): the caller's own, even when it is gone
        // (P6), or the cleanup. Remove member (M1-11): the owner of the live household deletes
        // another's, who is not the owner after the request either, with the marker written in it.
        delete: (x, hid, uid) => {
            const home = x.before.get(household(hid));
            const own = x.signedIn && uid === x.uid;
            const leave = own && !!x.old && home?.deleted === false && home.ownerUid !== x.uid;
            const target = uid !== x.uid && x.after.get(household(hid))?.ownerUid !== uid;
            const marked = x.after.get(marker(hid, uid))?.removedAt === NOW;
            const removes = owns(x, hid) && target && marked;
            return leave || (own && home?.deleted === true) || cleanup(x, hid) || removes;
        },
    },
    // The removed markers: the owner gets, lists and deletes them, in a live household (M1-11) or
    // in the tombstone's cleanup (M1-95). Remove member writes one (M1-11): a create holds only
    // removedAt, an overwrite of a leftover one changes only removedAt (P4).
    "households/{hid}/removed/{uid}": {
        get: marks,
        list: marks,
        delete: marks,
        create: (x, hid, uid) => keysAre(x.doc, ["removedAt"]) && writesMarker(x, hid, uid),
        update: (x, hid, uid) => only(x.old, x.doc, ["removedAt"]) && writesMarker(x, hid, uid),
    },
    // Invites (M1-12), each while the household is live: get, any signed-in user (verified; they
    // need the code, HH-03); list, a member whose query fixes householdId and, unless the owner,
    // createdBy as the caller (#280); create (below); delete, its creator or the owner, any member
    // once it has expired, or the joiner in the join batch. Under a tombstone the owner's cleanup gets,
    // lists (on householdId) and deletes them (M1-95), and their creator lists (on householdId and
    // createdBy) and deletes their own (#281).
    "invites/{code}": {
        get: (x) => {
            const hid = String(x.old?.householdId);
            return (x.signedIn && live(x.before, hid)) || cleanup(x, hid);
        },
        list: (x) => {
            const hid = x.where.householdId;
            const own =
                x.where.createdBy === x.uid ||
                x.before.get(household(String(hid)))?.ownerUid === x.uid;
            if (typeof hid !== "string") return false;
            const mine = live(x.before, hid) && isMember(x.before, hid, x.uid) && own;
            const left = tombstone(x.before, hid) && x.where.createdBy === x.uid;
            return (x.signedIn && (mine || left)) || cleanup(x, hid);
        },
        create: (x, code) => createsInvite(x, x.doc, code),
        delete: (x, code) => {
            const hid = String(x.old?.householdId);
            const exp = x.old?.expiresAt;
            const expired =
                exp instanceof Date && exp.getTime() < Date.now() && isMember(x.before, hid, x.uid);
            // The joiner's: no member doc before the request, one after it that names this code.
            const joiner =
                !isMember(x.before, hid, x.uid) &&
                x.after.get(member(hid, x.uid))?.viaInvite === code;
            const who =
                x.old?.createdBy === x.uid ||
                x.before.get(household(hid))?.ownerUid === x.uid ||
                expired ||
                joiner;
            const left = tombstone(x.before, hid) && x.old?.createdBy === x.uid;
            return (x.signedIn && ((live(x.before, hid) && who) || left)) || cleanup(x, hid);
        },
    },
    // Lists (M2-07, M2-08): the creator gets them and queries them on createdBy == uid, a member of
    // the live sharedWith household on sharedWith == hid; the creator creates them (createsList).
    // Update list: the rename (shape 1), name (L1) and updatedAt, by the creator or such a member;
    // sharedWith and updatedAt (shape 2), by the creator, null to her live household or to null;
    // or to null by the owner of the live household, the creator no member of it (M2-14).
    // The counter write (shape 3, M2-10): the counts, countedItem and updatedAt, by the people of
    // shape 1, counting its item's change (countsChange), never while the list is deleting. The flag
    // (shape 4, M2-11): deleting set true and updatedAt, by the people of shape 1. Delete list
    // (M2-11): by the same people, only while it is deleting, with a history once it is cleared (M3-09.1). The order (shape 5, M2-270.2): sort HAND or KIND
    // and updatedAt, by the people of shape 1, never while deleting, the first time with the order document.
    // The start of its history (shape 6, M3-08): historyFrom now, once, and updatedAt, by the people of shape 1,
    // never while it is deleting.
    "lists/{lid}": {
        get: (x) => x.signedIn && (x.old?.createdBy === x.uid || shares(x, x.old?.sharedWith)),
        list: (x) => x.signedIn && (x.where.createdBy === x.uid || shares(x, x.where.sharedWith)),
        create: (x, lid) => createsList(x, x.doc, lid),
        update: (x, lid) => {
            const own = x.old?.createdBy === x.uid;
            const now = x.doc.updatedAt === NOW && listInts(x.doc);
            const rename = only(x.old, x.doc, ["name", "updatedAt"]) && validName(x.doc.name, 80);
            const to = x.doc.sharedWith;
            const unshared = own && x.old?.sharedWith === null;
            // M3-09: a list with a history is shared by shape 7 alone, which starts what others read anew.
            const past = !!x.old && "historyFrom" in x.old;
            const share = to === null || (unshared && !past && shares(x, to));
            // M2-14, the owner's unshare in Remove member: to null, by the owner of the live
            // sharedWith household, the creator without a member doc there after the request.
            const [from, creator] = [x.old?.sharedWith, x.old?.createdBy];
            const removed =
                typeof from === "string" &&
                typeof creator === "string" &&
                owns(x, from) &&
                !isMember(x.after, from, creator);
            const shape2 =
                only(x.old, x.doc, ["sharedWith", "updatedAt"]) &&
                ((own && share) || (to === null && removed));
            const counter = ["itemCount", "haveCount", "countedItem", "updatedAt"];
            const shape3 =
                only(x.old, x.doc, counter) &&
                typeof x.doc.countedItem === "string" &&
                !deleting(x.old) &&
                countsChange(x, lid);
            const shape4 = only(x.old, x.doc, ["deleting", "updatedAt"]) && x.doc.deleting === true;
            const known = (!!x.old && "sort" in x.old) || x.after.has(order(lid));
            const sort = x.doc.sort === "HAND" || x.doc.sort === "KIND";
            const shape5 =
                only(x.old, x.doc, ["sort", "updatedAt"]) && sort && known && !deleting(x.old);
            const first = !!x.old && !("historyFrom" in x.old) && x.doc.historyFrom === NOW;
            const shape6 =
                only(x.old, x.doc, ["historyFrom", "updatedAt"]) && first && !deleting(x.old);
            const hidden = x.doc.historyFrom === NOW && x.doc.historyPrivate === true;
            const shareKeys = ["sharedWith", "historyFrom", "historyPrivate", "updatedAt"];
            const shape7 =
                only(x.old, x.doc, shareKeys) && unshared && past && hidden && shares(x, to);
            // The end of its history (shape 8, M3-09.1): with historyPrivate by the creator alone.
            const cleared = only(x.old, x.doc, ["historyCleared", "updatedAt"]);
            const all = own || (!!x.old && !("historyPrivate" in x.old));
            const shape8 = cleared && x.doc.historyCleared === true && deleting(x.old) && all;
            const people = own || shares(x, x.old?.sharedWith);
            const shapes = rename || shape3 || shape4 || shape5 || shape6 || shape8;
            return x.signedIn && now && ((shapes && people) || shape2 || shape7);
        },
        delete: (x) =>
            x.signedIn &&
            deleting(x.old) &&
            (!x.old || !("historyFrom" in x.old) || x.old.historyCleared === true) &&
            (x.old?.createdBy === x.uid || shares(x, x.old?.sharedWith)),
    },
    // Items (M2-09): whoever follows the list reads them; create (createsItem); update, name, have
    // and the years with updatedAt and updatedBy, never createdBy or createdAt but in the anonymise
    // (M2-12's own uid, M2-13's former members; anonymises). M2-10: a create, a
    // delete (of a stored item with have) and a flip of have are counted; a flip changes nothing else.
    // M2-11: while the list is deleting, a delete is not counted, even of a missing item, also in
    // one request with the list delete.
    "lists/{lid}/items/{iid}": {
        get: follows,
        list: follows,
        create: (x, lid, iid) => createsItem(x, x.doc, lid, iid),
        update: (x, lid, iid) => {
            const keys = only(x.old, x.doc, [...YEARS, "name", "have", "updatedAt", "updatedBy"]);
            const flip = x.old?.have !== x.doc.have;
            const alone = only(x.old, x.doc, ["have", "updatedAt", "updatedBy"]);
            const counted = alone && counts(x, lid, iid, 0, x.doc.have === true ? 1 : -1);
            const edits = keys && writesItem(x, x.doc, lid) && (!flip || counted);
            return edits || anonymises(x, lid);
        },
        delete: (x, lid, iid) => {
            const flagged = deleting(x.before.get(`lists/${lid}`));
            const have = !!x.old && "have" in x.old;
            const counted = have && counts(x, lid, iid, -1, x.old?.have === true ? -1 : 0);
            return follows(x, lid) && (flagged || counted);
        },
    },
    // The order of a list (M2-270.2, K14): read by whoever follows the list, no query; the start; a move
    // (M2-270.2.1) changes placed alone, never while the list is deleting; deleted only while it is, also
    // when missing.
    "lists/{lid}/order/hand": {
        get: follows,
        create: startsOrder,
        update: (x, lid) =>
            only(x.old, x.doc, ["placed"]) &&
            validPlaces(x.doc.placed) &&
            !deleting(x.before.get(`lists/${lid}`)) &&
            follows(x, lid),
        delete: (x, lid) => deleting(x.before.get(`lists/${lid}`)) && follows(x, lid),
    },
    // The logs of a list (M3-08): one's own always; the others' by whoever follows the list (seesLogs). A
    // log is made (makesLog) and closed (M3-09, closesLog), and deleted with the list (M3-09.1, clears).
    "lists/{lid}/history/{log}": {
        get: (x, lid) =>
            x.signedIn && !!x.old && (x.old.uid === x.uid || seesLogs(x, lid, x.old.since)),
        list: (x, lid) => x.signedIn && (x.where.uid === x.uid || seesLogs(x, lid, x.from)),
        create: makesLog,
        update: closesLog,
        delete: (x, lid) => clears(x, lid, "since"),
    },
    // The entries of a log (M3-08.1, readsEntry); a get of one that is not there, in one's own log too. Written
    // with their change (M3-08.1.1, writesEntry), never changed, deleted with the list (M3-09.1, clears).
    "lists/{lid}/history/{log}/changes/{cid}": {
        get: (x, lid, log) => readsEntry(x, lid, log, x.old?.at),
        list: (x, lid, log) => readsEntry(x, lid, log, x.from),
        create: writesEntry,
        delete: (x, lid) => clears(x, lid, "at"),
    },
    // Anyone, even signed out (START-01); no client writes.
    "config/app": { get: () => true },
};

// The world after the writes of a request, in order (no request writes one document twice); the
// recount runs (recount.ts) step their world with it.
export function apply(world: World, writes: Write[]): World {
    const after = new Map(world);
    for (const w of writes) {
        const old = after.get(w.path);
        if (w.op === "delete") after.delete(w.path);
        else if (w.op === "set") after.set(w.path, w.data);
        else if (old) after.set(w.path, { ...old, ...w.data });
    }
    return after;
}

// Each read, or each write of a request, with its row and method and whether the row allows it:
// a set is a create when there is no doc, an update when there is, and an update needs the doc.
export function explain(world: World, c: Caller, r: Request): { row: string; allowed: boolean }[] {
    const after = r.op === "commit" ? apply(world, r.writes) : world;
    const signedIn = c.auth === "verified";
    const { where = {}, from }: { where?: Doc; from?: Date } = r.op === "list" ? r : {};
    const who = { uid: c.uid, authed: c.auth !== "anonymous", signedIn };
    const x = { ...who, before: world, after, where, from };
    const asks =
        r.op === "commit" ? r.writes : [{ ...r, path: r.op === "list" ? `${r.path}/-` : r.path }];
    return asks.map((w) => {
        const old = world.get(w.path);
        const method = w.op === "set" ? (old ? "update" : "create") : w.op;
        for (const [template, row] of Object.entries(ROWS)) {
            const ids = new RegExp(`^${template.replace(/\{\w+\}/g, "([^/]+)")}$`).exec(w.path);
            const doc = after.get(w.path) ?? {};
            const allowed =
                ids &&
                (method !== "update" || old) &&
                row[method]?.({ ...x, old, doc }, ...ids.slice(1));
            if (ids) return { row: `${template} ${method}`, allowed: allowed === true };
        }
        return { row: `${w.path} ${method}`, allowed: false };
    });
}

export function decide(world: World, caller: Caller, request: Request): "allowed" | "denied" {
    return explain(world, caller, request).every((e) => e.allowed) ? "allowed" : "denied";
}
