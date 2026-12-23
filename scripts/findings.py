"""The findings parser shared by spawn_msg.py and round_rows.py (M1-231), and by the scripts that follow (M1-232, M1-233, M1-234).

Reads a PR's comment list (REST `issues/N/comments` items) and returns the review rounds in the fenced `json` findings blocks of the
OWNER's finished round comments whose WORKER-RESULT role is reviewer, recheck-reviewer, second-reviewer or design-reviewer (REVIEW.md "Findings format";
a comment that starts `ROUND IN PROGRESS` is skipped, its findings are partial).

Two modes of `rounds`:
  lenient (default, spawn_msg.py): a block it cannot read is skipped, as a spawn message must still be written.
  strict (round_rows.py): a block that is a findings block (its text names `round`, `reviewed_range` or `findings`) and is malformed is a
  FindingsError naming the comment, never a skipped round. A JSON block that is no findings block (a state block) is ignored in both.
"""

from __future__ import annotations

import json
import os
import re
import subprocess
from collections.abc import Callable, Container, Iterable, Mapping, Sequence
from pathlib import Path
from typing import Any, NamedTuple, NoReturn, cast

import orch_wake

FetchError = orch_wake.FetchError
# The closing fence starts its own line or follows the JSON's last `}` (#890 R1, #898); no valid JSON line ends in ``` otherwise.
JSON_BLOCK_RE = re.compile(r"^```json[ \t]*\n(.*?(?:^|\}[ \t]*))```[ \t]*$", re.S | re.M)
RANGE_HEAD_RE = re.compile(r"\s*([0-9a-f]{7,40})\b")  # a round's reviewed_range end: short SHAs and trailing text occur
RANGE_BASE_RE = re.compile(r"\s*([0-9a-f]{7,40})")
FINDING_ID_RE = re.compile(r"[RSD]([1-9][0-9]*)-[0-9]+")
SEVERITIES = ("blocker", "major", "minor", "nit")
ABOVE_NIT = ("blocker", "major", "minor")
OPEN_STATUSES = ("open", "disputed")
STATUSES = ("open", "fixed", "disputed", "withdrawn", "deferred")
SESSION_RE = re.compile(r"[A-Za-z0-9_-]{1,100}")
RESULT_HEADER_RE = re.compile(r"^WORKER-RESULT[ \t]*$", re.M)
RESULT_LINE_RE = re.compile(r"(?:[-*][ \t]+)?([a-z_]+):[ \t]*(.*?)[ \t]*")
RESULT_FIELDS = ("status", "role", "session", "branch", "needs_owner")
ROLE_RE = re.compile(r"([A-Za-z-]+)(?![^ \t;,])")  # `role: recheck-reviewer; task: M1-244` still reads the role
PRIMARY_ROLES = ("reviewer", "recheck-reviewer")
ROUND_ROLES = PRIMARY_ROLES + ("second-reviewer", "design-reviewer")  # the only WORKER-RESULT roles whose comment's round block counts (#937 M2, M1-251)
# M1-263.1.1: a reviewer's `batch: N` line, N the round's number within its batch
BATCH_LINE_RE = re.compile(r"^[ \t]*`?batch:[ \t]+([1-9][0-9]*)`?[ \t]*$", re.M)
# M1-274, the Sonnet review trial (ORCHESTRATION 7.2.4): a reviewer's `trial: sonnet` (a round of a trial PR) or `trial: opus-check` line
TRIAL_LINE_RE = re.compile(r"^[ \t]*`?trial:[ \t]+(sonnet|opus-check)`?[ \t]*$", re.M)
FINDINGS_HINT_RE = re.compile(r'"(?:round|reviewed_range|findings)"')
MAX_PAGES = 30
# A deferral line as the decider writes it (FOLLOW-UPS 6): `R9-03 minor -> #52 (target M1)` in the PR body list,
# `[decision:] defer R9-03 -> #52` in a decision comment.
DEFER_RE = re.compile(r"^[ \t]*(?:[-*][ \t]+)?(?:decision:[ \t]*)?(?:defer[ \t]+)?`?([A-Z]\d+-\d+)`?(?:[ \t]+[a-z]+)?[ \t]*(?:→|->)[ \t]*#(\d+)", re.M)
# a decision comment's header: `decision: deferrals of #894`
DECISION_PR_RE = re.compile(r"^[ \t]*(?:decision:[ \t]*)?deferrals?[ \t]+of[ \t]+#(\d+)\b", re.I | re.M)
DEFERRED_SECTION_RE = re.compile(r"^#{2,4}[ \t]+Deferred follow-ups[ \t]*$(.*?)(?=^#{1,4}[ \t]|\Z)", re.S | re.M)


class FindingsError(Exception):
    pass


class Round(NamedTuple):
    round: int
    head: str | None  # the end of reviewed_range (None when unreadable, lenient mode only)
    verdict: str
    cid: object  # the comment id
    findings: list[dict[str, Any]]
    base: str | None = None  # the start of reviewed_range
    created_at: str = ""  # the comment's date, YYYY-MM-DD (strict mode only)
    session: str = ""  # the `session:` line of the comment's WORKER-RESULT ("" when it has none)
    role: str = ""  # the `role:` line of the comment's WORKER-RESULT ("" when it has none)
    goldens: tuple[str, tuple[str, ...]] | None = None  # M1-256: (verdict, files) of the block's optional `goldens` key; None when it has none


def round_of(fid: str) -> int:
    # _check_finding checks ids in strict mode only; a bad id from the lenient mode raises here
    return int(cast("re.Match[str]", FINDING_ID_RE.fullmatch(fid)).group(1))


def is_primary(e: Round, n: int) -> bool:
    """The comment is round n's primary reviewer's: it carries an R<n> id, or (no own S/D id) has the role reviewer or recheck-reviewer."""
    kinds = {f["id"][0] for f in e.findings if round_of(f["id"]) == n}
    return "R" in kinds or (not kinds & {"S", "D"} and e.role in PRIMARY_ROLES)


def batch_marks(body: str, rnd: int) -> list[int]:
    """The numbers of the `batch: N` lines of one findings comment of round `rnd`; one above the round cannot be its number in a batch."""
    return [n for n in map(int, BATCH_LINE_RE.findall(body)) if n <= rnd]


def batch_round(comments: Iterable[Any], history: Sequence[Round]) -> int | None:
    """The batch number of the last round of `history` (a Round list): the highest `batch: N` of the latest round that has one, plus the round
    numbers after it (#1158; a round that cannot be read counts too; an Opus check, `trial: opus-check`, takes none, M1-274). None when no round has
    a line (a one-batch PR)."""
    bodies = {c.get("id"): str(c.get("body", "")) for c in comments if isinstance(c, dict)}
    checks: set[int] = set()
    for n in sorted({r.round for r in history}, reverse=True):
        texts = [bodies.get(r.cid, "") for r in history if r.round == n]
        mark = max((m for t in texts for m in batch_marks(t, n)), default=None)
        if mark is not None:
            return mark + sum(k not in checks for k in range(n + 1, history[-1].round + 1))
        if any("opus-check" in TRIAL_LINE_RE.findall(t) for t in texts):
            checks.add(n)
    return None


def one_line(text: object) -> str:
    return re.sub(r"\s+", " ", str(text)).strip()


def _fail(cid: object, why: str) -> NoReturn:
    raise FindingsError(f"comment {cid}: {why}")


def _check_finding(cid: object, f: object) -> None:
    if not isinstance(f, dict) or not isinstance(f.get("id"), str) or not FINDING_ID_RE.fullmatch(f["id"]):
        _fail(cid, f"a finding has no id of the form R1-01 (R, S or D, round, number): {one_line(f)[:80]}")
    if f.get("severity") not in SEVERITIES:
        _fail(cid, f"finding {f['id']} has severity {f.get('severity')!r}, not one of {', '.join(SEVERITIES)}")
    if f.get("status") not in STATUSES:
        _fail(cid, f"finding {f['id']} has status {f.get('status')!r}, not one of {', '.join(STATUSES)}")


GOLDENS_VERDICTS = ("intended", "not_intended")


def _check_goldens(cid: object, g: Any) -> tuple[str, tuple[str, ...]]:
    """(verdict, sorted file names) of a block's `goldens` key (M1-256), or a FindingsError: never read as intended when unclear."""
    ok = (
        isinstance(g, dict)
        and g.get("verdict") in GOLDENS_VERDICTS
        and isinstance(g.get("files"), list)
        and g["files"]
        and all(isinstance(f, str) and f.strip() and not re.search(r"[\s,()]", f) for f in g["files"])
    )
    if not ok:
        _fail(cid, 'goldens is not {"verdict": "intended" or "not_intended", "files": [names without spaces, commas or brackets]}')
    return g["verdict"], tuple(sorted(set(g["files"])))


def _strict_round(
    cid: object, data: Mapping[str, Any], created: object
) -> tuple[int, str, str, list[dict[str, Any]], str, str, tuple[str, tuple[str, ...]] | None]:
    """The checked Round of one findings block, or a FindingsError naming the comment."""
    rnd = data.get("round")
    if isinstance(rnd, bool) or not isinstance(rnd, int) or rnd < 1:
        _fail(cid, f"round is {rnd!r}, not a whole number from 1")
    rng = data.get("reviewed_range")
    base, _, end = rng.partition("..") if isinstance(rng, str) else ("", "", "")
    base_m, head_m = RANGE_BASE_RE.fullmatch(base), RANGE_HEAD_RE.match(end)
    if not base_m or not head_m:
        _fail(cid, f"reviewed_range {rng!r} is not <base>..<head> with SHAs of 7 to 40 hex digits")
    found = data.get("findings")
    if not isinstance(found, list):
        _fail(cid, "findings is missing or not a list")
    for f in found:
        _check_finding(cid, f)
    verdict = data.get("verdict")
    if not isinstance(verdict, str) or not verdict.strip():
        _fail(cid, "verdict is missing")
    if not isinstance(created, str) or not re.match(r"[0-9]{4}-[0-9]{2}-[0-9]{2}", created):
        _fail(cid, "created_at is missing or not a date (the row's date is never guessed)")
    goldens = _check_goldens(cid, data["goldens"]) if "goldens" in data else None
    return rnd, head_m.group(1), one_line(verdict), found, base_m.group(1), created[:10], goldens


def result_lines(body: str) -> dict[str, str]:
    """{field: raw value} of the first WORKER-RESULT block of body (the lines after the header at a line start, so a quoted block never
    counts); the first line of a field wins and a `- ` bullet counts. {} when there is no header."""
    m = RESULT_HEADER_RE.search(body)
    got: dict[str, str] = {}
    for ln in body[m.end() :].splitlines() if m else ():
        line = RESULT_LINE_RE.fullmatch(ln)
        if line and line.group(1) in RESULT_FIELDS and line.group(1) not in got:
            got[line.group(1)] = line.group(2)
    return got


def result_fields(body: str) -> dict[str, str]:
    """result_lines with the role cut to its word ("" when it has none) and a session that is no session id emptied (R1-04: never written)."""
    got = result_lines(body)
    if "role" in got:
        role = ROLE_RE.match(got["role"])
        got["role"] = role.group(1) if role else ""
    if "session" in got and not SESSION_RE.fullmatch(got["session"]):
        got["session"] = ""
    return got


def rounds(comments: Iterable[Any], strict: bool = False) -> list[Round]:
    """[Round] sorted by round (comment order within a round), from the OWNER's finished round comments only (see the module text)."""
    out: list[Round] = []
    for c in comments:
        if not isinstance(c, dict) or c.get("author_association") != "OWNER" or not isinstance(c.get("body"), str):
            continue
        if c["body"].lstrip().startswith("ROUND IN PROGRESS"):
            continue
        fields = result_fields(c["body"])
        role = fields.get("role", "")
        if role and role not in ROUND_ROLES:
            continue  # another role's comment (an implementer's reply, an approver's note) carries no round, whatever block it quotes or pastes
        # no role at all: the block is still checked in strict mode (a reviewer that forgot its WORKER-RESULT is told), but never counted
        counts = role in ROUND_ROLES
        cid = c.get("id", "?")
        for m in JSON_BLOCK_RE.finditer(c["body"]):
            try:
                data = json.loads(m.group(1))
            except json.JSONDecodeError:
                if strict and FINDINGS_HINT_RE.search(m.group(1)):
                    _fail(cid, "the findings block is not valid JSON")
                continue
            if strict and isinstance(data, dict) and any(k in data for k in ("round", "reviewed_range", "findings")):
                rnd, head, verdict, found, base, day, goldens = _strict_round(cid, data, c.get("created_at"))
                if counts:
                    out.append(Round(rnd, head, verdict, cid, found, base, day, fields.get("session", ""), role, goldens))
                break
            if not counts or not isinstance(data, dict) or isinstance(data.get("round"), bool) or not isinstance(data.get("round"), int):
                continue
            found = [f for f in data["findings"] if isinstance(f, dict) and isinstance(f.get("id"), str)] if isinstance(data.get("findings"), list) else []
            end = RANGE_HEAD_RE.match(str(data.get("reviewed_range", "")).partition("..")[2])
            out.append(
                Round(
                    data["round"],
                    end.group(1) if end else None,
                    one_line(data.get("verdict", "unknown")),
                    cid,
                    found,
                    session=fields.get("session", ""),
                    role=role,
                )
            )
            break
    return sorted(out, key=lambda r: r.round)


def latest_findings(history: Iterable[Round]) -> dict[str, dict[str, Any]]:
    """Finding id -> its latest record (a later round overrides an earlier one)."""
    latest: dict[str, dict[str, Any]] = {}
    for r in history:
        for f in r.findings:
            latest[f["id"]] = f
    return latest


def owner_texts(comments: Iterable[Any]) -> list[str]:
    return [c["body"] for c in comments if isinstance(c, dict) and c.get("author_association") == "OWNER" and isinstance(c.get("body"), str)]


def pr_scoped(text: str, pr: int | None) -> list[str]:
    """The parts of a decision comment that are PR `pr`'s: a `decision: deferrals of #N` header scopes the lines below it, up to the next header,
    to PR N (#917: a state-issue decision for another PR must not link this PR's finding of the same id). Text before the first header, and a
    text with none, is kept. `pr` None keeps everything."""
    heads = list(DECISION_PR_RE.finditer(text))
    if pr is None or not heads:
        return [text]
    return [text[: heads[0].start()]] + [
        text[h.start() : (heads[i + 1].start() if i + 1 < len(heads) else len(text))] for i, h in enumerate(heads) if int(h.group(1)) == pr
    ]


def deferral_links(
    pr: Mapping[str, Any], comments: Iterable[Any], keep: Callable[[str, str], bool] | None = None, number: int | None = None
) -> dict[str, str]:
    """Finding id -> follow-up issue number, from the PR body's `### Deferred follow-ups` list (an owner-written PR only) and the owner's comments.
    keep(id, issue), when given, filters each pair before the last one per id wins. number, when given, is this PR: a decision comment's
    `deferrals of #N` header for another PR drops the lines it scopes (pr_scoped)."""
    texts = [part for t in owner_texts(comments) for part in pr_scoped(t, number)]
    body = pr.get("body")
    section = DEFERRED_SECTION_RE.search(body) if pr.get("author_association") == "OWNER" and isinstance(body, str) else None
    texts += [section.group(1)] if section else []
    return {m.group(1): m.group(2) for t in texts for m in DEFER_RE.finditer(t) if keep is None or keep(m.group(1), m.group(2))}


def is_deferred(record: Mapping[str, object], fid: str, links: Container[str]) -> bool:
    """A finding counts as deferred when its latest round JSON says `deferred`, or says anything but fixed, withdrawn or disputed while a link
    names it (ready_deferred, FOLLOW-UPS 4 step 3: the round JSON stays `open`)."""
    return record.get("status") == "deferred" or (fid in links and record.get("status") not in ("fixed", "withdrawn", "disputed"))


def open_above_nit(latest: Mapping[str, dict[str, Any]], links: Container[str] | None = None) -> dict[str, dict[str, Any]]:
    """Finding id -> record, for the findings that still block: open or disputed (until the reviewer withdraws it), above nit, not deferred.
    `latest` is latest_findings(); a link defers an open finding only, never a disputed one (is_deferred). The one rule behind approve_facts,
    defer and orch_wake (#937 M1)."""
    links = links or {}
    return {fid: f for fid, f in latest.items() if f.get("severity") in ABOVE_NIT and f.get("status") in OPEN_STATUSES and not is_deferred(f, fid, links)}


def flatten(data: Iterable[Any]) -> list[Any]:
    return [x for page in data for x in (page if isinstance(page, list) else [page])]


def read_json(dest: str | os.PathLike[str], name: str, need_list: bool = False) -> Any:
    try:
        text = (Path(dest) / name).read_text(encoding="utf-8")
    except OSError as e:
        raise FindingsError(f"{name}: cannot read ({e.strerror or e})") from None
    if not text.strip():
        raise FindingsError(f"{name}: empty (never read as no data)")
    try:
        data = json.loads(text)
    except json.JSONDecodeError:
        raise FindingsError(f"{name}: not JSON") from None
    if need_list:
        if not isinstance(data, list):
            raise FindingsError(f"{name}: not a list (an API error body?)")
        return flatten(data)
    if not isinstance(data, dict):
        raise FindingsError(f"{name}: not an object (an API error body?)")
    return data


def fetch_list(run: Callable[[list[str]], subprocess.CompletedProcess[str]], path: str) -> list[Any]:
    """Every item of a REST list endpoint, paged with per_page and page; a failed or empty answer is an error (FetchError)."""
    items: list[Any] = []
    for page in range(1, MAX_PAGES + 1):
        call = ["gh", "api", path, "-X", "GET", "-f", "per_page=100", "-f", f"page={page}"]
        text = orch_wake._need(run, call)  # type: ignore[no-untyped-call]  # justified: orch_wake is not typed yet
        got = orch_wake._pages(text, " ".join(call))  # type: ignore[no-untyped-call]  # justified: orch_wake is not typed yet
        if not isinstance(got, list):
            raise FetchError(f"{' '.join(call)}: the answer is not a list")
        items += got
        if len(got) < 100:
            return items
    raise FetchError(f"{path}: more than {MAX_PAGES} pages")
