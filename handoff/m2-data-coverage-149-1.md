# Handoff: M2-149.1 (branch m2/data-coverage-149-1)

Delete this file in the PR's final commit.

## Goal
`:core:data` coverage counts its emulator tests and has a floor (docs/tasks.toml M2-149.1, issue #865).

## Done
- `-Ptally.deviceCoverage=true` (plugin `tally.device.coverage`) in the ui job, one JaCoCo report of the JVM and emulator tests;
  `coverage_impact.py --device` prints the `core/data+emulator` row and enforces `core/data/coverage-floor.properties`.
- Self-review (verifier subagent): 2 minors and 2 nits fixed; its nit 3 (report.xml not in the failure artifact) left.
- `scripts/verify.sh`: all steps green (ci-scope-tests fixed and rerun; PIT rerun alone after a memory kill).

## Next (in order)
1. A ui job run (needs the PR non-draft). Asked: PR comment 8034782514, and sent to the successor orchestrator
   (session_013srDQjaDhdaCc6uMsWYPLs, named in #1430; the spawn message's orchestrator is inactive). From its log take the row and timings.
2. Raise the floor to about 2 points under the measured percent; add the commit's five rows to docs/metrics/coverage.csv
   (four from `./gradlew koverXmlReport :core:domain:pitest` + `coverage_impact.py --figures` at that commit).
3. PR body: measured figure, ui job before (1944 to 2358 s, emulator step 1920 to 2296 s, five runs of 2026-12-24) and after,
   plus the added tasks' time from the log (MT1). Over about a minute: move collection to main only and say so.
4. #1431 (moves ui to ci-slow.yml): merge main with a merge commit when it lands. #1428 is merged in.
5. Final commit: status = "done" in docs/tasks.toml, delete this file.

## Facts that save time
- Orchestrator message of 11:24Z: after #1431 the ui job is split into parallel jobs behind a job named `ui` (a separate PR).
  The coverage design already survives it: the report merges every *.ec from files, no connected run needed (checked locally).
- No KVM here: emulator tests cannot run locally. PIT takes about 840 s here; give background runs a long timeout.
