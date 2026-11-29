# Handoff: M1-127 keyless rules deploy workflow (branch tooling/rules-deploy-127b)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
M1-127 (docs/tasks.toml, its notes; owner decisions 7239676323 item 2 and 7242591575 on #399). Tooling env (TALLY_TASK=tooling).

## Done
- Split of M1-127: the read-back is M1-133 (#434, merged as 95a1dcc). This branch is PR B (main merged in, bc1aebc): workflow,
  checker, tests, M1.md R1/R7, M1-127 depends_on + M1-133. Test-first throughout; self-review (verifier) findings fixed, see the PR body.

## Next (in order)
1. Review rounds on PR B: fix every finding above nit (or dispute with a reason), minors of about 30 lines or fewer too.
   gitleaks 8.28.0 before every push (never write a raw 40-hex sha into a handoff or doc); plain push only.
2. The final commit sets M1-127 `status = "done"` and deletes this file.

## Facts that save time
- firebase-tools 15.36.0 checks Service Usage before a rules deploy and fails on a 403 (lib/deploy/firestore/prepare.js,
  lib/ensureApiEnabled.js): the service account of M1-O19 needs more than roles/firebaserules.admin (in the PR body, for #426).
- Local `main` is stale; count lines with `git diff --numstat origin/main`. `nix-shell-live` fails only inside a git worktree.

## Waiting on the owner
- M1-O19 (#426)
