# Handoff: M2-366 (branch m2/verified-email-remembered-366)

Delete this file in the PR's final commit.

## Goal
M2-366: a confirmed email is remembered on the phone, also when Continue was never tapped (PR #1683).

## Done
- Fix and emulator tests, pushed at 45d20c8. Full `scripts/verify.sh` passed there.

## Next (in order)
1. When #1664 is in: merge `main`.
2. In `RememberedVerificationEmulatorTest.kt` change the trace tag `M1-129 AUTH-02.1` to `M2-366 AUTH-02.1 AUTH-06.7`.
3. Set M2-366 `status = "done"` in `docs/tasks.toml`, delete this file, push, refresh the PR body.
4. Read the `ui` job: it is the first run of the new emulator tests (none here, no KVM).

## Open findings
- none

## Facts that save time
- A process killed for memory left `app/build/kspCaches` corrupt ("Number of loaded files in snapshots differs"): delete that directory.
