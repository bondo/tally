# Handoff: M1-200 (branch m1/detekt-2-200)

Delete this file in the PR's final commit.

## Goal
Migrate detekt to 2.0.0-alpha.6 and compose-rules to 0.6.8 (closed Dependabot PR #537), no rule lost, no baseline.

## Done (local commits on m1/detekt-2-200; only the first two are pushed)
- ddc6547 fixtures for MagicNumber and UnusedPrivate* (pushed); 0d2a5d2 red tests for the type-resolved wiring guard (pushed).
- Migration commit: dev.detekt 2.0.0-alpha.6, compose-rules 0.6.8, detekt.yml (UnusedPrivateMember -> UnusedPrivateFunction and
  UnusedPrivateProperty, `build: maxIssues: 0` removed), report API (xml->checkstyle, md->markdown, txt gone), typed fixtures
  (LongParameterList, UnusedPrivate* run only with type resolution in 2.x), guard `detekt_type_resolution_problems`, tallyChecks wiring
  for JVM modules, verification-metadata regenerated from scratch (+ aapt2 osx/windows), ADR 0001, tasks.toml M1-200 done.
- verify.sh: all green except `guards` ("removed check setting: maxIssues: 0"; scripts/guards.sh). Not worked around.

## Plan from the orchestrator (owner decision 7454621469 on #593)
1. Push what the guard allows (done). Do not work around it.
2. M1-202 (own branch m1/detekt-typed-findings-202 from main, own session): fix the type-resolved findings in :app and :core:data
   (28 on :app: 12 UnnecessaryLaunchedEffect, 11 InjectDispatcher, 2 ReadOnlyComposable, 2 ImplicitDefaultLocale, 1 UseOrEmpty).
3. M1-203 (tooling worker): guards.sh accepts removing detekt.yml `build: maxIssues: 0` under detekt 2.
4. After M1-202 and M1-203 merged: merge main into m1/detekt-2-200, push, then wire type resolution for :app and :core:data
   (apply dev.detekt in configureAndroidModule, tallyChecks dependsOn detektMain, detektTest, detektDebugAndroidTest for them,
   extend the guard + its tests, fixtures stay), regenerate verification metadata again, run verify.sh, open the draft PR
   (body: rules list; no rule dropped; UnusedPrivateMember split), WORKER-RESULT.

## Facts that save time
- Regenerating metadata: command in docs/ANDROID-BEST-PRACTICES.md section 11; `--refresh-dependencies` hit a 429 twice, the third try worked (11 min).
- Pre-commit/pre-push hooks run the whole tree (~4 min).
- The removal list of the regenerated file includes non-detekt stale entries (lifecycle-runtime-compose 2.9.4, byte-buddy 1.10.9, ...): the reviewer should check CI.
