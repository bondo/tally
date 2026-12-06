# ADR 0001: detekt 2.0.0-alpha.6

Status: accepted, supersedes "stay on 1.23.8" (M0, 2026-11); changed by M1-200 (2026-12).

## Context
PLAN section 5.4 asked M0 to evaluate detekt 2.x and stay on 1.23 while 2.x was not stable. M1-200 moved to 2.x because
compose-rules 0.6.x (Dependabot group #537, owner decision 7452728764) is built against detekt 2 and 1.23.8 is the last 1.x.
No stable 2.0.0 exists: the latest is `2.0.0-alpha.7`; we use `alpha.6`, the version compose-rules 0.6.8 is built against.
Dependabot does not propose the next 2.x alpha by itself (id `dev.detekt` is a new group), so re-check by hand.

## What changed in the migration
| | 1.23.8 | 2.0.0-alpha.6 |
|---|---|---|
| Plugin id / group | `io.gitlab.arturbosch.detekt` | `dev.detekt` (`dev.detekt.gradle.Detekt`, `...extensions.DetektExtension`) |
| `build: maxIssues: 0` | zero findings allowed | section removed; any finding fails the task (the default) |
| `UnusedPrivateMember` | one rule | `UnusedPrivateFunction` and `UnusedPrivateProperty` (+ `UnusedPrivateClass`), same `ignoreAnnotated: ['Preview']` |
| Reports | `xml`, `txt`, `md`, `html`, `sarif` | `checkstyle` (was `xml`), `markdown` (was `md`), `html`, `sarif`; `txt` is gone |
| `buildUponDefaultConfig` in build-logic | `= true` | `Property<Boolean>`: `.set(true)` |
| Renamed default rules | `EmptyKtFile`, `MayBeConst` | `EmptyKotlinFile`, `MayBeConstant` (on by default, not in our config) |
| Type resolution | rules marked `@RequiresTypeResolution` | 21 more active rules need it, among them `LongParameterList`, `UnusedPrivateFunction`, `UnusedPrivateProperty`, `UnsafeCast`, `UnreachableCode`, `UnnecessarySafeCall`, `ImplicitDefaultLocale`, `UseRequire`, `UseCheckOrError`; a source-only run skips them silently |
| Rules gone | | none of ours; of the defaults, `UnnecessaryAbstractClass` has no 2.x rule of that name (`AbstractClassCanBeConcreteClass` and `AbstractClassCanBeInterface` are new defaults) |

## Gate
`testDetektRules` (root `build.gradle.kts`) runs fixtures under `config/detekt/fixtures`: the violating ones must produce each
rule, the clean ones nothing. The rules that need types have typed fixtures (`violating-typed`, `clean-typed`; the
latter has the Compose runtime on its classpath). `scripts/check_build_guards.py` keeps `tallyChecks` of each JVM module
dependent on `detektMain` and `detektTest`.

## Known gap
`:app` and `:core:data` had only the root's source-only detekt. Owner decision 7454621469 on #593: no rule is lost, so the
type-resolved tasks (`detektMain`, `detektTest`, `detektDebugAndroidTest`) are turned on for them once their findings are
fixed (M1-202, a trial run raised 28 on `:app`). Until then the Kotlin compiler warnings and Android Lint are what
cover those rules on Compose, ViewModel and data code.
