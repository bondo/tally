plugins {
    alias(libs.plugins.tally.jvm.library)
    alias(libs.plugins.kover)
    alias(libs.plugins.licensee)
    alias(libs.plugins.tally.pitest)
}

// M0.5-10: shipped dependencies must be on the owner's licence allowlist.
apply(
    from =
        isolated.rootProject.projectDirectory
            .file("config/licensee/policy.gradle")
            .asFile,
)

dependencies {
    // M1-60: observable state (Flow) in domain interfaces, e.g. SessionState (checklist section 4).
    api(libs.kotlinx.coroutines.core)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotest.runner)
    testImplementation(libs.kotest.assertions)
    testImplementation(libs.kotest.property)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.konsist)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    // The shared test-JVM network block has its own tests; running the domain tests runs them too.
    dependsOn(":core:testing:test")
    // M2-113 (issues 1202, 1207 T-01): the architecture tests read every module's sources through relative Files, which Gradle cannot
    // see. Declared here, a change anywhere in them reruns this task and misses the build cache, so CI cannot stay green on a stale
    // result. scripts/check_build_guards.py check 7 fails a test that reads a path no input names.
    inputs
        .files(
            fileTree(isolated.rootProject.projectDirectory) {
                include(
                    "app/src/**",
                    "core/data/src/**",
                    "core/testing/src/**",
                    "core/testing-android/src/**",
                    "processdeath/src/**",
                )
            },
        ).withPropertyName("moduleSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

kover {
    reports {
        verify {
            rule("domain line coverage") {
                minBound(95)
            }
            rule("domain branch coverage") {
                minBound(90, kotlinx.kover.gradle.plugin.dsl.CoverageUnit.BRANCH)
            }
        }
    }
}

// M1-05 (PLAN P16): mutation testing so tests without real assertions cannot satisfy the coverage gate.
// M1-124: the task comes from tally.pitest (build-logic), not gradle-pitest-plugin, which isolated projects mode rejects.
// The floor is 80 (owner decision, issue 15): raise it later, never lower it (scripts/check_pit_config.py).
pitest {
    targetClasses.set(listOf("dk.bjarkebjarke.tally.domain.*"))
    targetTests.set(listOf("dk.bjarkebjarke.tally.domain.*"))
    // PIT defaults without VOID_METHOD_CALLS: Kotlin's generated null checks (Intrinsics.checkNotNull*) are equivalent mutants no test
    // can kill, and avoidCallsTo would drop every mutant on a line that calls them. Conditionals, returns and arithmetic stay mutated.
    mutators.set(
        listOf(
            "CONDITIONALS_BOUNDARY",
            "INCREMENTS",
            "INVERT_NEGS",
            "MATH",
            "NEGATE_CONDITIONALS",
            "EMPTY_RETURNS",
            "FALSE_RETURNS",
            "TRUE_RETURNS",
            "NULL_RETURNS",
            "PRIMITIVE_RETURNS",
        ),
    )
    mutationThreshold.set(80)
    // M2-390: CI runs PIT in parts (eight since M2-390.1), and by name alone one part got most of the slow classes.
    // These are the slowest, with estimated thread-seconds; PitestPlugin.kt deals them out by these weights. It only
    // chooses the part: every class is mutated.
    // Estimate (2026-12-27, one full local run, 4 threads, --verbosity=VERBOSE): the time between two "Running mutation"
    // log lines, shared among the up to four classes then in work. Measure again when one part's CI time nears 20 minutes.
    // The threshold holds on each part, so check every part's score before changing a weight: M2-390.1 measured again and
    // kept these, as weights from the new times would have left one part at 78.9%.
    partWeights.set(
        mapOf(
            "dk.bjarkebjarke.tally.domain.list.Conflict" to 799,
            "dk.bjarkebjarke.tally.domain.household.SelfHealNotices" to 658,
            "dk.bjarkebjarke.tally.domain.list.Conflicts" to 533,
            "dk.bjarkebjarke.tally.domain.list.OpenHistory" to 525,
            "dk.bjarkebjarke.tally.domain.list.StackFold" to 520,
            "dk.bjarkebjarke.tally.domain.account.DeleteAccount" to 510,
            "dk.bjarkebjarke.tally.domain.session.PasswordAccount" to 334,
            "dk.bjarkebjarke.tally.domain.list.QueuedRecord" to 250,
            "dk.bjarkebjarke.tally.domain.session.SignedOutCleanup" to 241,
            "dk.bjarkebjarke.tally.domain.list.StackFoldKt" to 213,
            "dk.bjarkebjarke.tally.domain.list.LostAfterRestart" to 197,
            "dk.bjarkebjarke.tally.domain.list.StepWaits" to 175,
            "dk.bjarkebjarke.tally.domain.list.StepPlans" to 172,
            "dk.bjarkebjarke.tally.domain.list.Placement" to 172,
            "dk.bjarkebjarke.tally.domain.list.OpenHistories" to 167,
            "dk.bjarkebjarke.tally.domain.session.CutReadsKt" to 164,
        ),
    )
    outputFormats.set(listOf("XML", "HTML"))
    timestampedReports.set(false)
}
