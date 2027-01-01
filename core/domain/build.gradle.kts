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
    // M2-390: CI runs PIT in parts (nine since M2-390.2), and by name alone one part got most of the slow classes.
    // These are classes with estimated thread-seconds; PitestPlugin.kt deals them out by these weights and the rest by
    // name. It only chooses the part: every class is mutated.
    // Estimate (M2-390.2, 2026-12-28, one full local run, 4 threads, --verbosity=VERBOSE): the time between two "Running mutation"
    // log lines, shared among the up to four classes then in work. Measure again when one part's CI time nears 20 minutes.
    // The slowest class sets the longest part, as one class cannot be in two parts, so more parts do not shorten it: the
    // small classes listed here are those that would otherwise join it by name, or make another part too slow.
    // M3-11.1.3.1.1 (2026-12-30): the twelve classes of the history's fold (StackFold, Conflict, Conflicts, MyWrites, TakenSteps
    // and so on, and StepWaits) measured again in the same way, divided by 1.4: that machine was so much slower for the others.
    // The threshold holds on each part, so check every part's score before changing a weight: M2-390.1 measured again and
    // kept the weights of M2-390, as new ones would have left one part at 78.9%. With these nine parts the lowest is 84%.
    partWeights.set(
        mapOf(
            "dk.bjarkebjarke.tally.domain.list.StackFold" to 2649,
            "dk.bjarkebjarke.tally.domain.list.Conflict" to 1994,
            "dk.bjarkebjarke.tally.domain.list.Conflicts" to 1403,
            "dk.bjarkebjarke.tally.domain.list.StackFoldKt" to 1191,
            "dk.bjarkebjarke.tally.domain.household.SelfHealNotices" to 706,
            "dk.bjarkebjarke.tally.domain.account.DeleteAccount" to 557,
            "dk.bjarkebjarke.tally.domain.list.StepWaits" to 423,
            "dk.bjarkebjarke.tally.domain.list.MyWrites" to 417,
            "dk.bjarkebjarke.tally.domain.list.OpenHistory" to 394,
            "dk.bjarkebjarke.tally.domain.list.StepTap" to 345,
            "dk.bjarkebjarke.tally.domain.list.QueuedRecord" to 251,
            "dk.bjarkebjarke.tally.domain.list.ListOrderKt" to 245,
            "dk.bjarkebjarke.tally.domain.list.ConflictsKt" to 240,
            "dk.bjarkebjarke.tally.domain.list.Places" to 237,
            "dk.bjarkebjarke.tally.domain.list.TakenSteps" to 237,
            "dk.bjarkebjarke.tally.domain.list.KeptLists" to 230,
            "dk.bjarkebjarke.tally.domain.session.SignedOutCleanup" to 205,
            "dk.bjarkebjarke.tally.domain.list.StepPlans" to 203,
            "dk.bjarkebjarke.tally.domain.list.LostAfterRestart" to 195,
            "dk.bjarkebjarke.tally.domain.session.PasswordAccount" to 184,
            "dk.bjarkebjarke.tally.domain.list.HistoryEntry" to 169,
            "dk.bjarkebjarke.tally.domain.list.Placement" to 168,
            "dk.bjarkebjarke.tally.domain.list.OpenHistories" to 162,
            "dk.bjarkebjarke.tally.domain.session.SignOut" to 161,
            "dk.bjarkebjarke.tally.domain.list.LogLines" to 144,
            "dk.bjarkebjarke.tally.domain.list.HistoryStep" to 143,
            "dk.bjarkebjarke.tally.domain.list.OtherSide" to 143,
            "dk.bjarkebjarke.tally.domain.list.HistoryChange" to 137,
            "dk.bjarkebjarke.tally.domain.session.SessionEnds" to 98,
            "dk.bjarkebjarke.tally.domain.list.OverviewReads" to 96,
            "dk.bjarkebjarke.tally.domain.connectivity.ConnectivityKt" to 95,
            "dk.bjarkebjarke.tally.domain.session.SessionNoteLocalUserData" to 95,
            "dk.bjarkebjarke.tally.domain.session.EmailLimits" to 84,
            "dk.bjarkebjarke.tally.domain.list.Wanted" to 71,
            "dk.bjarkebjarke.tally.domain.list.DeniedLists" to 67,
            "dk.bjarkebjarke.tally.domain.export.ExportedList" to 66,
            "dk.bjarkebjarke.tally.domain.list.FormerMembers" to 66,
            "dk.bjarkebjarke.tally.domain.list.LineWhat" to 66,
            "dk.bjarkebjarke.tally.domain.export.Export" to 65,
            "dk.bjarkebjarke.tally.domain.household.HouseholdLocalUserData" to 62,
            "dk.bjarkebjarke.tally.domain.list.HandOrderKt" to 62,
            "dk.bjarkebjarke.tally.domain.list.HandOrder" to 61,
            "dk.bjarkebjarke.tally.domain.list.History" to 59,
            "dk.bjarkebjarke.tally.domain.list.PinnedListsKt" to 59,
            "dk.bjarkebjarke.tally.domain.list.Place" to 57,
            "dk.bjarkebjarke.tally.domain.list.ListChanges" to 55,
            "dk.bjarkebjarke.tally.domain.list.TripNumbers" to 55,
            "dk.bjarkebjarke.tally.domain.Validation" to 54,
            "dk.bjarkebjarke.tally.domain.list.ItemSavePlan" to 39,
            "dk.bjarkebjarke.tally.domain.session.OpenFollowUps" to 30,
            "dk.bjarkebjarke.tally.domain.session.SecondFactor" to 25,
            "dk.bjarkebjarke.tally.domain.start.UpdateRechecks" to 25,
            "dk.bjarkebjarke.tally.domain.household.InviteLink" to 21,
        ),
    )
    outputFormats.set(listOf("XML", "HTML"))
    timestampedReports.set(false)
}
