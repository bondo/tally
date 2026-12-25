# Handoff: M2-199.1.2.2 (branch m2/archive-repo-199-1-2-2)

Delete this file in the PR's final commit.

## State
- Done and pushed at 0b8a720, started from #1581's head 24bb66d. 479 counted lines against 24bb66d.
- Full `scripts/verify.sh` at 0b8a720: all steps passed (some skipped), 2613 s wall-clock. Emulator tests run only in CI's `ui` job.
- Self-review (verifier) on 61c33b8: the trace tag and the minor and nits are fixed in 0b8a720.

## Next
- Open no PR before #1581 is in main; the orchestrator writes then. Take main in with a merge commit, open the draft PR
  (template, test evidence above), delete this file.
- PR body: rows M2-199.1.2 and M2-199.1.2.2 are done; needs label test:upgrade (orchestrator); merge after the owner
  approved the deploy of M2-199.

## Waiting on the owner
- none beyond the deploy approval of M2-199
