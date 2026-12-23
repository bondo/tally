# Orchestrator state: issue body template

Copy everything below the line into the state issue body (label `orchestrator-state`). Rules:
[`ORCHESTRATION.md`](ORCHESTRATION.md) §3. Only the active orchestrator edits it. The body has three parts:

1. **Prose**: the two sentences below and, when needed, short free text for the owner. Nothing in it is read by a script.
2. **Generated summary**, between the two `state:summary` markers. Never edit it by hand: edit the block and run
   `scripts/state_body.py render body.md > new.md`. It is lean on purpose (M1-120, M1-248): sessions counted by role and status, branches counted by kind (with PR, without PR,
   parked or superseded), one line naming the PRs in flight, counts for the scheduled tasks and the in-flight decisions, and each Next step cut at about 200 characters. The block has every row and the full text.
3. **One fenced `json` block**, the state itself (schema 1, checked by `scripts/state_body.py validate`). Every top-level field is mandatory.
   In a row, the fields that carry the meaning are mandatory too (session: `id`, `role`, `spawned`, `status`, and `expects` unless a branch row for its `branch` or `pr` carries it (`render` then drops `expects`, except one that starts with `archive`, the sweep's marker, M1-262.2); `checked` is optional and dropped by `render`; branch:
   `name`, `disposition`); the others may be left out when empty (see the field notes). Unknown, missing or wrongly typed fields fail the check. `tasks.py --state` reads the claimed
   and in-review task ids from this block (§4.3).

One command does the whole round trip (M1-158): `python3 -I scripts/state_body.py apply --issue <state issue> EDIT` (EDIT is a JSON file or `-`;
`--dry-run` prints the diff and writes nothing). It fetches the body, lays EDIT over the block, renders, runs `validate` with the issue's comment
count and PATCHes once, only when the result is valid and the body is unchanged since the fetch. EDIT merges objects and replaces other fields;
`sessions` / `branches` take rows merged by `id` / `name` (`{"id": ID, "remove": true}` or, for a branch, `{"name": B, "remove": true}` drops one; a null clears an optional field such as `"note": null`). A list in a row (`tasks`, `in_review`, `tags`) must keep every item the row has; an edit that drops one, a null too, is refused unless the row carries `"replace": true` (M1-250). A claim (a first claim; for a second one send the old ids and the new one):
`{"sessions": [{"id": "session_X", "tasks": ["M1-9"]}], "updated": {"at": "...", "after": "..."}}`; a task in review:
`{"branches": [{"name": "m1/x", "in_review": ["M1-9"]}]}`; `{"next": ["..."]}` replaces the next steps. Prose edits still use the steps below.

Intent verbs (M1-264) build the EDIT for one change and refuse a bad one before it is applied; all take `--issue N [--repo O/N] [--dry-run]` and then run the same fetch, render, validate and one PATCH:
`claim --session ID --task T...` (refused: unknown session, a task another session holds); `spawned --session ID --role R [--expects TEXT] [--tag T] [--branch B] [--pr N] [--task T] [--at TIME]`
(refused: id known, task held, neither `expects` nor a branch row); `archived --session ID --sweep-comment ID` (drops the row; refused until that comment holds the session's `# metrics:session` row, or while a trigger fires into it);
`merged --pr N` (drops the branch row and its `in_review`; refused when a session would be left without `expects` or a branch row); `trigger add --id ID --fires-into SESSION --purpose TEXT [--next-run TIME]` and `trigger drop --id ID`.

Read, edit, check, write by hand (prose changes, or when `apply` cannot express the edit):

```bash
gh api repos/{owner}/{repo}/issues/<state issue> --jq .body > state.md   # the current state issue, ORCHESTRATION.md §3.4
# ... edit the block in state.md (and the prose) ...
python3 -I scripts/state_body.py render state.md > new.md                 # regenerates the summary, canonical block
python3 -I scripts/state_body.py validate --comments "$(gh api repos/{owner}/{repo}/issues/<state issue> --jq .comments)" new.md
gh api -X PATCH repos/{owner}/{repo}/issues/<state issue> -F body=@new.md
```

`validate` exits 1 with every problem on stderr (do not write a body that fails). A valid body prints `ok: ...` and, when the body is
25000 bytes or more or the issue has 500 or more comments, one `rotate:` line (ORCHESTRATION.md §3.5): rotate at the next handover boundary.
Keep the whole body under that limit: history goes into comments or onto the PR concerned, not into the body.

Field notes (the schema in `scripts/state_body.py` wins):
* Times are UTC, `2026-11-23T05:33Z`. `usage.state` is one of the §3.1 states. `tasks_ref` is the one ref that carries `docs/tasks.toml`
  (the ready query reads it from here, §4.3).
* Optional row fields (M1-120, owner decision 7140391316 item 3: the body kept its 15000-byte limit then and gets leaner; the limit is 25000 since M1-266): session `tags`
  (`[]`), `branch`, `pr` (null), `tasks` (`[]`), `note`; branch `holder`, `pr`, `reviewed_through`, `unreviewed_since` (null), `in_review`
  (`[]`). Leaving a field out means its empty value; `render` writes the canonical lean form (it drops empty fields, so a body that still
  spells them out shrinks on the next render). An **omitted `holder`** is the one `implementer` session whose `branch` is this branch (none:
  no holder); with two implementers on a branch it is an error, name the holder. Write `"holder": null` to say no holder although an
  implementer sits on the branch. `tasks.py --state` treats a row without `tasks` or `in_review` as empty.
* `sessions[].tasks` are the claims; release them when a row is `archived` or `failed`: `{"id": ID, "tasks": [], "status": "archived", "replace": true}`. `branches[].in_review` are the tasks
  awaiting review or merge. A task id appears in at most one session row.
* `owner_queue[].kind` is `todo`, `question` or `approval`; `then` is the orchestrator's follow-up action.
* `follow_ups` is the count line of `tasks.py followups`; `open` is the sum of the four severities.
* `next` has 1 to 3 concrete actions a cold successor can take. Re-schedule the check-in on every wake (§1.1 cadence: 3 h idle, 45 min in flight).
* `decisions` lists only the one-off owner decisions still in flight (comment id and a few words); the standing rules are in `docs/DECISIONS.md`. A new issue after a rotation carries over only the in-flight ones.

---

Living state for the Tally orchestrator. Process: docs/ORCHESTRATION.md. Do not edit
unless you are the orchestrator named in the block; comment instead.

<!-- state:summary: generated by scripts/state_body.py render from the JSON block below; edit the block -->
(the summary is generated here: run `render`)
<!-- /state:summary -->

```json
{
  "schema": 1,
  "orchestrator": {"session": "session_EXAMPLE", "since": "2026-11-23T05:33Z", "predecessor": null, "depth": 0},
  "updated": {"at": "2026-11-23T05:33Z", "after": "wake: no change"},
  "inbox_since": "2026-11-23T05:00Z",
  "tasks_ref": "main",
  "usage": {"state": "ok", "read_at": "2026-11-23T05:33Z"},
  "sessions": [
    {"id": "session_EXAMPLE2", "role": "implementer", "tags": ["batch:M1-9", "pr:319"], "branch": "claude/example", "pr": 319, "tasks": ["M1-09"], "spawned": "2026-11-23T04:00Z", "status": "running"},
    {"id": "session_EXAMPLE3", "role": "reviewer", "branch": "claude/example", "pr": 319, "spawned": "2026-11-23T05:00Z", "status": "running"}
  ],
  "branches": [
    {"name": "claude/example", "pr": 319, "in_review": ["M1-09"], "reviewed_through": "abc1234", "disposition": "next round"}
  ],
  "triggers": [
    {"id": "trig_EXAMPLE", "fires_into": "session_EXAMPLE", "purpose": "check-in (§1.1 cadence)", "next_run": "2026-11-23T06:15Z"}
  ],
  "subscriptions": [319],
  "owner_queue": [
    {"kind": "todo", "task": "M1-O1", "issue": 14, "text": "Create the Firebase project", "then": "unblock M1-29"}
  ],
  "follow_ups": {"open": 0, "blocker": 0, "major": 0, "minor": 0, "nit": 0},
  "next": ["Review round 1 on PR 319 when the implementer pushes"],
  "decisions": [
    {"comment": 7076085601, "what": "comment rule and the JSON block"}
  ]
}
```

## Comments on the state issue (owner decision 7076085601 item 1)

Comments only for: `decision`, `batch approval:` records and `veto #N`, `handover`, `handover-ack`, `handover-released`, `takeover`,
`lock-lost`, `incident`, `PAUSED` / `RESUMED`, `metrics:*` blocks (on the metrics issue, ORCHESTRATION §6), the weekly digest, the one-line note for a `golden-update` or `big-pr` label
(PR, head SHA and round; owner decision 7082564807, ORCHESTRATION.md §1.1, §7.6) and the one-line design hand-off note (§8.5). Progress, check-ins and "no change" wakes
go to the body (`updated` in the block) or onto the PR concerned, never into a comment. Metrics rows are batched into one comment
per check-in on the metrics issue, with no prose, never into a decision comment. The older log kinds (`correction`, `todo-done`) are retired:
fix the body and say so in `updated.after`. Open questions for the owner go into the block's `owner_queue` (kind `question`, with
the recommendation in `text`) and, when the owner has to read them first, the prose above the summary.
