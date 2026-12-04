# Handoff: M1-20.1 invite link and join screen, app part (branch m1/invite-join-20)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
HH-03 app side (docs/milestones/M1.md, M1-19/M1-20/M1-21 paragraph). The site pages are M1-20.2.

## Done
- InviteLink (core/domain), PendingInvite, JoinViewModel, JoinScreen/JoinRoute, join entry in TallyApp, MainActivity wiring, autoVerify VIEW filter + ManifestSurfaceTest, en/da strings, tests. verify.sh all green.
- tasks.toml: M1-20.1 (done), M1-20.2 (todo); M1-20 stays todo until M1-20.2.

## Next (in order)
1. Review rounds on the PR (fresh reviewer per round).
2. M1-20.2 in its own PR (site/invite page, deletion page; check how /invite/<code> resolves on GitHub Pages).

## Decisions made
- Pending code is held in memory only (process death loses it); noted in the M1-20.1 row as a known gap.
- Test and fix are in one commit per step (the pre-commit hook rejects a non-compiling test); the red was an unresolved reference.

## Open findings
- none

## Commands to resume
```
git fetch origin m1/invite-join-20 && git checkout m1/invite-join-20
scripts/install-hooks.sh
scripts/verify.sh
```
