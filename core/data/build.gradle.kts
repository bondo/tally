plugins {
    alias(libs.plugins.tally.android.library)
    alias(libs.plugins.licensee)
    // M2-149 (issue 865): a report only, of the JVM tests, for docs/metrics/coverage.csv. No rule, and not in the root aggregate.
    alias(libs.plugins.kover)
    // M2-149.1: the JVM and emulator tests in one report, with -Ptally.deviceCoverage=true (floor: coverage-floor.properties).
    alias(libs.plugins.tally.device.coverage)
}

// M0.5-10, M1-66: :app ships this module, so its dependencies must be on the owner's licence allowlist too
// (the Google SDK terms lines in config/licensee/google-sdk-terms.txt, approved in M1-O14).
apply(
    from =
        isolated.rootProject.projectDirectory
            .file("config/licensee/policy.gradle")
            .asFile,
)

val firestoreRulesAssetDir = layout.buildDirectory.dir("generated/firestoreRules")
val syncFirestoreRulesAsset =
    tasks.register<Sync>("syncFirestoreRulesAsset") {
        from(isolated.rootProject.projectDirectory.file("firebase/firestore.rules"))
        into(firestoreRulesAssetDir)
    }

// A directory handed to the Android SourceSet API carries no task dependency, so every task that reads the test assets says so.
tasks.configureEach {
    if (name.contains("AndroidTest")) dependsOn(syncFirestoreRulesAsset)
}

// M2-113 (issue 1207 T-01): WriteShapesTest reads the checked-in write shapes through a relative File Gradle cannot see; without this
// input an edit to them leaves the test task UP-TO-DATE or cached. scripts/check_build_guards.py check 7 fails a test that reads a path no input names.
tasks.withType<Test>().configureEach {
    inputs
        .files(fileTree(isolated.rootProject.projectDirectory.dir("firebase")) { include("test/compat/**") })
        .withPropertyName("writeShapes")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

android {
    namespace = "dk.bjarkebjarke.tally.data"
    packaging.resources.excludes += "/META-INF/LICENSE*.md" // :core:testing in androidTest, as in :app

    // The tests restore the project's Firestore rules (FirebaseEmulator): they travel in the test APK's assets, synced from firebase/.
    sourceSets.getByName("androidTest").assets.srcDir(firestoreRulesAssetDir.get().asFile)
}

dependencies {
    // M1-67: implements the domain's session interfaces (M1-14) over Firebase; its public classes expose them.
    api(project(":core:domain"))
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.kotlinx.coroutines.play.services)
    // M2-41: async trace sections for the startup measurement (#713).
    implementation(libs.androidx.tracing)
    // M1-66: GoogleCredentials over Credential Manager with Sign in with Google. :app passes a CredentialManager in, and
    // on Android 13 and below that CredentialManager needs the Play services provider (lint CredentialDependency).
    api(libs.androidx.credentials)
    api(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)

    // M2-76: JVM tests of the write shapes (src/test).
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotest.assertions)
    // M2-166 (#1293): virtual time, so the re-registration wait does not depend on the runner's speed.
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.platform.launcher)

    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(project(":core:testing-android"))
    androidTestImplementation(project(":core:testing"))
}
