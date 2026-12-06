# Handoff: M1-202 (branch m1/detekt-typed-findings-202)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Fix every type-resolved detekt 2 finding in `:app` and `:core:data` on today's detekt 1 build, behaviour-preserving, so M1-200
can switch type resolution on with no rule loss (owner decision 7454621469 item 1 on #593). No suppression, baseline or config change.

## Done
- tasks.toml row M1-202 (slot 2).
- Typed detekt 2 trial (throwaway, not committed): 28 findings in `:app`, 0 in `:core:data` (main + androidTest analysed together,
  no compiler errors). `:core:data` has no unit-test source set.

## Findings (app/src/..., detekt 2.0.0-alpha.6 + compose-rules 0.6.8, --analysis-mode full)
- InjectDispatcher: main/ApplicationScope.kt:28 (Default), main/household/HouseholdModule.kt:35 (IO), main/start/GateModule.kt:39 (IO);
  test/household/PreferencesHouseholdNameStoreTest.kt:76, test/start/NameStepRoutingTest.kt:59, test/start/StartRoutingTest.kt:57,
  test/update/PreferencesMinVersionStoreTest.kt:22,29,30,36,45 (all Unconfined)
- UnnecessaryLaunchedEffect: account/AccountScreen.kt:64, account/AccountScreens.kt:27, account/AccountSnackbar.kt:24,
  account/ChangePasswordScreen.kt:70, household/HouseholdScreen.kt:95, join/JoinScreen.kt:39,42, signin/SignInFlow.kt:36,
  signin/SignInScreen.kt:91, signin/VerifyEmailGateRoute.kt:20, signin/VerifyEmailScreen.kt:60,90
- MissingReadOnlyComposable: connectivity/NeedsConnectionMessage.kt:8, join/JoinScreen.kt:100
- UseOrEmpty: household/HouseholdViewModel.kt:57
- ImplicitDefaultLocale: test/OverhangMarkTest.kt:107, test/ThemeTokensTest.kt:78

## Commands to resume
```
git fetch origin m1/detekt-typed-findings-202 && git checkout m1/detekt-typed-findings-202
scripts/install-hooks.sh
scripts/verify.sh
```

## Facts that save time
- Reproducing the typed run: Gradle with detekt 2 needs new artifacts that dependency verification rejects, so use the detekt CLI
  instead: `dev.detekt:detekt-cli:2.0.0-alpha.6:all` plus `io.nlopez.compose.rules:detekt:0.6.8` and `common-detekt:0.6.8` as
  `--plugins`, from the Maven Central mirror (sha1 checked). Classpath: a throwaway task in a scratch worktree that writes
  `compileDebug{,UnitTest,AndroidTest}Kotlin.libraries` (plus javac output) to a file; analyse main+test sources together, since
  analysing test alone loses `internal` access (friend paths) and gives compiler errors. Config: config/detekt/detekt.yml with
  `build:` removed and `UnusedPrivateMember` split into `UnusedPrivateFunction`/`UnusedPrivateProperty`.

## Waiting on the owner
- none
