# Handoff: M2-270.4 (branch m2/my-order-domain-270-4)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Domain places, My order and moves (docs/milestones/M2.md section 9; docs/tasks.toml row M2-270.4).

## Done
- Code and tests pushed up to aa3917f. No PR: above 500 counted lines, waiting for the orchestrator's size decision.
- Full `scripts/verify.sh`: all steps passed (some skipped), mutation 1190 s, run before the last test-only assertion; that one passed
  the targeted domain tests and the pre-commit hook.
- Self-review (verifier): 1 major, 3 minor, 3 nits. Fixed: the major (an unconfirmed add moved up rewrote every row between), the two
  vacuous properties, the stored clock guess, the removed-item test, K4's "simulated" wording.

## Next (in order)
1. Do what the orchestrator decides on size (`big-pr` or split), then open the draft PR.
2. PR body: say that the scale test holds 300 turns, not the 2,000 behind K4's "about 800 places".

## Decisions made
- `HandOrder` takes `start` as a list of ids; reading the joined text is M2-270.5's (implementer).
- Unconfirmed adds are a set of ids beside the items, as `ListItem` has no such flag (implementer).
- Places at the very ends of the range (only a modified app writes them) can leave no room: the list is renumbered and Undo of that
  move may not restore the order (implementer).
- K4 worst case corrected in M2.md from about 500 to about 800 places per write over 2,000 moves; moves 260 and 277 reproduce.

## Open findings
- none above nit; verifier nit 7 is the size.

## Commands to resume
```
git fetch origin m2/my-order-domain-270-4 && git checkout m2/my-order-domain-270-4
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- After a killed Gradle daemon (out of memory), `app:kspDebugKotlin` can fail with "Number of loaded files in snapshots differs":
  `rm -rf app/build/kspCaches app/build/generated/ksp`.
- Keep the 2,000-item cases in `HandOrderScaleTest`, a spec of their own: in one spec with the properties PIT took far longer.

## Waiting on the owner
- none
