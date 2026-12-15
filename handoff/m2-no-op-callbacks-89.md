# Handoff: M2-89 (branch m2/no-op-callbacks-89)

Delete this file in the PR's final commit.

## State
- Commit 1 (c588273e): rule `ArchitectureRules.noOpCallbackDefaultViolations` + `NoNoOpCallbackDefaultsTest` (trace: M2-89). Pushed.
- Commit 2 (caa77e28): production defaults removed (TallyApp x2, HomeScreen, OpenListScreen/Route, VerifyEmailRoute, AccountActions, ExportActions, ManageActions, AccountScreen/HouseholdActions/TallyApp bundle params); required params moved before `modifier` (detekt); tests use `NoOpCallbacks.kt` wrappers (unit) and `TallyAppNoOps.kt` (androidTest). Compiles; hooks pass.

## Open
- PR is about 970 counted lines (823 added, 147 removed), above 500: split before round 1 (task note: action bundles and their parameters into M2-89.1). Wrappers are 320 of the added lines.
- Not run yet: unit tests of app (`scripts/verify.sh --fast` skips unit tests; record run times in PR body), `docs/tasks.toml` status = "done" (leave until split decided), M2-89.1 task row if split.
