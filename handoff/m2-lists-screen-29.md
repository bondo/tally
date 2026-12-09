# Handoff: M2-29 Lists screen (branch m2/lists-screen-29)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
LIST-01 Lists screen (wireframes 02, 03) replacing the M1 home; docs/milestones/M2.md, M2-29 row.

## Done
- ListRows (domain, property + case tests), ListsViewModel (overview + household member names + last-opened),
  HomeScreen with rows, private/shared marker, "Shared by <name>", progress "n of m", "No items yet", FAB "Create list",
  empty state, Hilt binding for Lists, en + da strings, Compose tests per criterion (HomeScreenListsTest).
- docs/tasks.toml: M2-29 set to done.

## Next (in order)
1. Orchestrator: review round, then golden-update; push the goldens (home empty goldens change: FAB added).

## Decisions made
- The "Create list" button and a row tap are callbacks that TallyApp does not wire yet (M2-30.1 creates, M2-31 opens).
- Fully drawn waiting for the overview's first value (M2-41) is not added: M2-41 has not landed (its row adds it).
- The UI step's test and screen are one commit (a Compose test cannot compile against a screen without the new
  parameters); the domain and view model steps are test-first with stubs.

## Open findings
- none yet

## Commands to resume
```
git fetch origin m2/lists-screen-29 && git checkout m2/lists-screen-29
scripts/install-hooks.sh
scripts/verify.sh --fast
```

## Facts that save time
- A stale Gradle failed-resolution cache made the first commit fail: `./gradlew --refresh-dependencies help` fixed it.
- The pre-commit hook takes about 4 minutes; detekt needs the stubs to use every parameter.

## Waiting on the owner
- nothing
