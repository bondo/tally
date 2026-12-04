# Handoff: M1-20.1 invite link part 1 (branch m1/invite-join-20)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
HH-03 plumbing: link format, pending code, intent filter. The rest is M1-20.2 to M1-20.4 (docs/tasks.toml).

## Done
- InviteLink, PendingInvite, autoVerify filter + test, MainActivity hand-off. The full tested draft of the join screen is commit ac4f402 on this branch (verify was green there).

## Next (in order)
1. Review rounds on the PR.
2. M1-20.2, M1-20.3, M1-20.4 as separate PRs.

## Decisions made
- Split because the whole was about 900 changed lines (guard 600, split limit 500).
- Test and code in one commit (the hook rejects a non-compiling test); the red was an unresolved reference.

## Open findings
- none

## Commands to resume
```
git fetch origin m1/invite-join-20 && git checkout m1/invite-join-20
scripts/install-hooks.sh
scripts/verify.sh
```
