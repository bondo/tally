# CLAUDE.md: rules for agents working on Tally

Read `docs/PLAN.md` (section for your task) and your handoff file in `handoff/` if one exists. Shared household
lists app: Kotlin, Compose, Firebase (Firestore + Auth), no Cloud Functions, English + Danish.

## Run checks with one command
- `scripts/verify.sh` (quiet: one line per step, details only for failures). `--fast` skips unit tests.
  Do not run raw Gradle or npm test commands for general verification, and do not paste full logs anywhere.
- First thing in a fresh clone: `scripts/install-hooks.sh`.
- Failure in CI: delegate log reading to the `ci-triage` subagent.

## Rules enforced by tools (do not try to get around them)
- No `--no-verify`, no force-push, no push to `main`, no `git reset --hard`/`stash`/`checkout .` with
  uncommitted changes (commit a WIP commit first). The PreToolUse hook blocks these.
- Process files are read-only for you: every path in `PROTECTED` of `scripts/hooks/pretooluse_guard.py` (the whole list: `CLAUDE.md`, `REVIEW.md`, `agents/`, `.claude/`, `.github/`, `.githooks/`, `scripts/guards.sh`, `scripts/pr_size.py`, `scripts/test_pr_size.py`, `scripts/install-hooks.sh`, `scripts/merge_ready.py`, `scripts/test_merge_ready.py`, `scripts/repo_slug.py`, `scripts/test_repo_slug.py`, `scripts/test_process_docs.py`, `scripts/mark-ready.sh`, `scripts/update-branch.sh`, `scripts/hooks/`, .tools/, `scripts/install_linters.sh`, `scripts/linters.pins`).
  Only sessions started with `TALLY_TASK=tooling` may edit them.
  If you think one needs a change, say so in the PR description.
- Never disable or skip a test, add a baseline, lower a threshold, or add a suppression. If a check is wrong, ask.
  A suppression needs `// justified: <specific reason>` on the same line, at least 3 words of letters (the guard checks that); reviewers check the content.
- Never commit secrets or `google-services.json`.

## How to work
- Test-first for ALL code, tooling included (hooks, guards, scripts, CI checks, metrics, status line): commit a failing test
  first (the commit order shows it), with negative cases, wired into `scripts/verify.sh` and CI (four kinds of commit need
  none: `docs/ORCHESTRATION.md` §2.0). A bug fix starts with a
  test that fails for the right reason. Domain logic gets property tests. Reviewers flag untested changes.
- One PR = one concern, about 400 changed lines or fewer.
- Strings only in resources, always English and Danish (`values/` and `values-da/`). Plurals use `<plurals>`.
- Domain code (`core/domain`) is pure Kotlin, whole-number arithmetic only, no floating point.
- Firestore rules changes need allow and deny tests in `firebase/test`.
- Tests name their acceptance lines in trace tags and follow the row's risk class (`docs/TESTING.md`).
- Match existing style; spotless and detekt run in the pre-commit hook.

## Reading and reporting
- Read what you need to understand the change, and read whole files you edit before editing them.
- Broad "where is X" searches may go to the `explorer` subagent; for your own task, read directly. Report results; do not narrate.

## Context and handoff
- The status line shows context %. Implementers hand off at about 30% (`agents/roles.yaml` `context`), the orchestrator at 400k tokens or 80% of its window (`docs/ORCHESTRATION.md` §5).
  A hook is the backstop for every session: it reminds once at the step boundary (60% of a 1M window, 40% of a 200k one:
  hand off at the next step boundary) and once at the hard stage (70% / 60%: finish the current step only), and again after a
  compaction. To hand off, write `handoff/<branch>.md` from `handoff/TEMPLATE.md`, commit, and end the session.
- One implementer holds the branch across review rounds; a fresh implementer takes a fix round from `handoff/<branch>.md` when the running one is above 30% (`docs/ORCHESTRATION.md` §7.2); a fresh reviewer session per round. An idle container can be
  reclaimed, so end every turn with all work committed and pushed and the handoff file current. On the next message check your
  branch head against `git ls-remote`, rerun `scripts/install-hooks.sh`, and treat anything not on the remote as lost.

## Merging (owner decisions 7379631488, 7412178313, 7680868799, 8088970830, 8155946279)
- Only the orchestrator session that holds the lock merges, and only with `python3 -I scripts/merge_ready.py`, from a clean
  checkout of `origin/main`. Every other session never merges.
- Except as the next bullet says, a PR with clean reviews and green checks is merged without asking the owner, also when no
  human has reviewed it: separate reviewer agents do the reviews, and an owner-only PR also needs its `batch approval:` record.
- A PR that touches `.claude/`, a network allowlist or a licence or permission acceptance still needs the owner's own
  approval. `veto #N` stops a merge. A merge the auto-mode check refuses is not repeated without the owner's word in that
  session, and is never made another way. A refusal holds back only that PR: every other PR the rules
  allow gets its own merge call, and the owner is told only after the check has refused that PR's own call. Details:
  `docs/ORCHESTRATION.md` §1.1 and §7.5.
- Who writes an owner-only PR's `batch approval:` record (a PR that is not owner-only needs none):
  - The orchestrator that holds the lock posts the low-risk record itself, with no approver session, when
    `python3 -I scripts/approve_facts.py --low-risk` passes on the PR's head (exit 0, no FAIL line). This is intended: it
    is the owner's standing rule (owner decision 7680868799), not the owner's approval of that PR. It never covers process
    files, the security-rules, sync-merge and release areas, `risk:high`, or a PR the script fails or cannot decide.
  - Until the owner decides otherwise, for a Dependabot bump that is owner-only just for dependency files and action
    re-pins (not `risk:high`, not in those three areas), the orchestrator posts its own record, with its own note, after
    doing the approver's checks itself (7412178313 item 2).
  - Any other record comes from a separate approver session or from the owner; for a PR that needs the owner's own approval
    (above), only from the owner. When the owner approves a merge in the orchestrator's session, the orchestrator posts the
    record for the owner and names that approval in it (7378458193 item 2). The owner's word to repeat a refused merge call
    is not such an approval: no record is posted from it.

## Reviews
- Process and finding format: `REVIEW.md`. Every round is a fresh reviewer with the whole PR diff. Max 4 rounds per batch (a one-batch PR: per PR).
  If round 4 still has findings above nit, one escalation reviewer per PR decides fix, split or owner; a fix gets one more fresh round,
  and anything above nit still open then goes to the owner. There is no second escalation.
- Reviewers never edit or push the PR branch: report only (a throwaway worktree is allowed, never pushed anywhere and deleted afterwards).
- Fix minors in the PR when the fix is small (about 30 changed lines or fewer). Defer only a larger or out-of-scope minor, by `docs/FOLLOW-UPS.md`.
- Role models and effort: `agents/roles.yaml`. Do not change your own effort or model.
