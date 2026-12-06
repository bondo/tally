# Handoff: M1-200 (branch m1/detekt-2-200)

Delete this file in the PR's final commit.

## Goal
Migrate detekt to 2.0.0-alpha.6 and compose-rules to 0.6.8 (closed Dependabot PR #537), no rule dropped, no baseline.

## Done
- Fixtures for MagicNumber and UnusedPrivate*, typed fixtures for rules that need types, detekt.yml, report API, plugin id, catalog.
- Guard `detekt_type_resolution_problems` in scripts/check_build_guards.py (tests first) and tallyChecks wiring for JVM modules.
- docs/adr/0001-detekt-version.md rewritten; docs/tasks.toml: M1-200 done, M1-201 added.

## Next (in order)
1. Push is blocked by the pre-push guard "removed check setting: maxIssues: 0" (scripts/guards.sh; detekt 2 has no `build:` section). Needs an owner/tooling decision.
2. When verification-metadata regeneration finishes (docs/ANDROID-BEST-PRACTICES.md section 11, then the aapt2 osx/windows jars), review the diff: only detekt, compose-rules and fixture-classpath coordinates changed.
3. verify.sh, open the draft PR (body: rules list, coverage gap M1-201).

## Open findings
- none yet
