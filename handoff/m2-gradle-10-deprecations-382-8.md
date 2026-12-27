# Handoff: M2-382.8 (branch m2/gradle-10-deprecations-382-8)

Delete this file in the PR's final commit.

## Goal
Remove the two Gradle 10 deprecations raised by Kover and detekt (docs/tasks.toml M2-382.8). Stopped: needs a split.

## Done
- Both reproduced on main; findings recorded in the M2-382.8 notes and new row M2-382.9. No build change committed.
- `scripts/verify.sh --fast` passed on the docs-only change (28m36s wall-clock).

## Next (in order)
1. Orchestrator decides the split (proposal in the PR's WORKER-RESULT).

## Decisions made
- No detekt bump in this PR: see the M2-382.8 notes (implementer).

## Open findings
- none (no review round)

## Commands to resume
```
git fetch origin m2/gradle-10-deprecations-382-8 && git checkout m2/gradle-10-deprecations-382-8
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Reproduce: `./gradlew :app:detektBenchmark koverXmlReport -Dorg.gradle.deprecation.trace=true --warning-mode all --rerun-tasks` (about 13 min; `--no-configuration-cache` is rejected under isolated projects).
- Trial a version with `--dependency-verification lenient`; a real bump regenerates gradle/verification-metadata.xml (docs/ANDROID-BEST-PRACTICES.md).

## Waiting on the owner
- none
