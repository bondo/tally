import com.android.build.api.artifact.SingleArtifact
import com.google.gms.googleservices.GoogleServicesTask
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.process.CommandLineArgumentProvider
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore

plugins {
    alias(libs.plugins.tally.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kover)
    alias(libs.plugins.licensee)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.google.services)
}

// M6-01 (owner decision 7436548042): the Play workflow (M6-03) passes the CI run number as -Ptally.versionCode. Play takes
// 1 to 2100000000; anything else fails the build here instead of at upload. Without the property it stays 1.
val playMaxVersionCode = 2_100_000_000
val appVersionCode =
    providers.gradleProperty("tally.versionCode").orNull.let { raw ->
        val code = raw?.takeIf { Regex("[1-9][0-9]{0,9}").matches(it) }?.toLong()
        when {
            raw == null -> 1

            code != null && code <= playMaxVersionCode -> code.toInt()

            else -> throw GradleException(
                "-Ptally.versionCode=\"$raw\" is not a Play version code: give a whole number from 1 to " +
                    "$playMaxVersionCode in plain digits (no sign, no leading zero), or leave the property out for 1.",
            )
        }
    }

// M2-42: the benchmark build's emulator suite ports, by default firebase/firebase.json's; -Ptally.benchmark.authPort and
// -Ptally.benchmark.firestorePort move them (M2-43.1's delaying proxy). Anything but a port 1 to 65535 fails the build.
val firebaseEmulators =
    (
        groovy.json
            .JsonSlurper()
            .parseText(
                providers
                    .fileContents(
                        isolated.rootProject.projectDirectory.file("firebase/firebase.json"),
                    ).asText
                    .get(),
            ) as Map<*, *>
    )["emulators"] as Map<*, *>

fun benchmarkEmulatorPort(service: String): Int {
    val property = "tally.benchmark.${service}Port"
    val raw = providers.gradleProperty(property).orNull
    val port = raw?.takeIf { Regex("[1-9][0-9]{0,4}").matches(it) }?.toInt()?.takeIf { it <= 65_535 }
    return when {
        raw == null -> ((firebaseEmulators[service] as Map<*, *>)["port"] as Number).toInt()

        port != null -> port

        else -> throw GradleException(
            "-P$property=\"$raw\" is not a port: give a whole number from 1 to 65535 in plain digits, or leave " +
                "the property out for firebase/firebase.json's (M2-42).",
        )
    }
}

// M6-01: release is signed with the Play upload key (MO-O10) only when both variables are set, as the Play workflow does
// from its environment secrets; neither keeps release unsigned (M1-33's release-smoke job). An empty value counts as unset
// (an absent GitHub secret reads as empty). The keystore lives outside the checkout, so it cannot be committed by accident.
// Tested by scripts/test_release_build_gate.py with a throwaway key.
// The alias the owner's keytool command uses (MO-O10); one password for store and key.
val uploadKeyAlias = "tally-upload"
val uploadKeystorePath = providers.environmentVariable("TALLY_UPLOAD_KEYSTORE").orNull?.takeIf { it.isNotEmpty() }
val uploadKeystorePassword =
    providers.environmentVariable("TALLY_UPLOAD_KEYSTORE_PASSWORD").orNull?.takeIf { it.isNotEmpty() }
val uploadKeystore =
    uploadKeystorePath?.let { path ->
        val checkout = isolated.rootProject.projectDirectory.asFile.canonicalFile
        val keystore = File(path)
        val problem =
            when {
                !keystore.isAbsolute -> "is not an absolute path"
                keystore.canonicalFile.startsWith(checkout) -> "is inside the checkout; keep it outside the checkout"
                !keystore.isFile -> "is not a file"
                else -> null
            }
        if (problem != null) throw GradleException("TALLY_UPLOAD_KEYSTORE=$path $problem (M6-01).")
        keystore
    }
if ((uploadKeystore == null) != (uploadKeystorePassword == null)) {
    val missing = if (uploadKeystore == null) "TALLY_UPLOAD_KEYSTORE" else "TALLY_UPLOAD_KEYSTORE_PASSWORD"
    throw GradleException(
        "$missing is not set: release signing with the upload key needs both TALLY_UPLOAD_KEYSTORE and " +
            "TALLY_UPLOAD_KEYSTORE_PASSWORD, or neither for an unsigned release (M6-01).",
    )
}

// AGP's validateSigningRelease only checks that the keystore exists: a wrong alias or password would fail at the very end,
// after R8. This opens the key first, before any release work, and never prints the password.
abstract class CheckUploadKey : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val keystore: RegularFileProperty

    // Internal: never in a cache key; the configuration cache stores it encrypted, as it does AGP's own signing config.
    @get:Internal abstract val password: Property<String>

    @get:Input abstract val alias: Property<String>

    @TaskAction
    fun check() {
        val file = keystore.get().asFile
        val secret = password.get().toCharArray()
        val store = KeyStore.getInstance("PKCS12")
        try {
            file.inputStream().use { store.load(it, secret) }
        } catch (e: IOException) {
            throw GradleException(
                "TALLY_UPLOAD_KEYSTORE: cannot open $file with TALLY_UPLOAD_KEYSTORE_PASSWORD (M6-01).",
                e,
            )
        }
        if (!store.isKeyEntry(alias.get())) {
            throw GradleException("TALLY_UPLOAD_KEYSTORE: $file has no key with the alias ${alias.get()} (MO-O10).")
        }
        try {
            checkNotNull(store.getKey(alias.get(), secret))
        } catch (e: GeneralSecurityException) {
            throw GradleException("TALLY_UPLOAD_KEYSTORE: cannot open the key ${alias.get()} in $file (M6-01).", e)
        }
    }
}

// M0.5-10: shipped dependencies must be on the owner's licence allowlist.
apply(
    from =
        isolated.rootProject.projectDirectory
            .file("config/licensee/policy.gradle")
            .asFile,
)

android {
    // M2-97: androidTest takes :core:testing, whose JUnit and kotest jars each carry a META-INF/LICENSE-notice.md.
    // The exclude applies to every APK of this module, which is harmless: no runtime code reads those license files.
    packaging {
        resources {
            excludes += "/META-INF/LICENSE*.md"
        }
    }

    namespace = "dk.bjarkebjarke.tally"

    defaultConfig {
        applicationId = "dk.bjarkebjarke.tally"
        targetSdk = 37
        versionCode = appVersionCode
        // The build number rides in the name so Android's app info shows which Play build is installed ("0.0.1 (1)" locally).
        versionName = "0.0.1 ($appVersionCode)"
        // M2-50.3: instrumented tests start the app on a Hilt test application (androidTest's HiltTestRunner).
        testInstrumentationRunner = "dk.bjarkebjarke.tally.HiltTestRunner"
        // M1-86 (owner decision 7110878938) made the Google sign-in switch; M1-154 (7272832415 item 3) turns it on in
        // v1. -Ptally.googleSignIn=false builds with it off (to look at the screens; the off state stays tested).
        buildConfigField(
            "boolean",
            "GOOGLE_SIGN_IN_ENABLED",
            (providers.gradleProperty("tally.googleSignIn").orNull != "false").toString(),
        )
    }

    signingConfigs {
        if (uploadKeystore != null && uploadKeystorePassword != null) {
            create("upload") {
                storeFile = uploadKeystore
                storeType = "pkcs12"
                storePassword = uploadKeystorePassword
                keyAlias = uploadKeyAlias
                keyPassword = uploadKeystorePassword
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("upload")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // M2-42: the startup measurement's build, release-like but debug-signed, on the emulator suite (src/benchmark). Neither
        // bundleRelease nor the Play workflow builds it (scripts/test_google_services_release_gate.py).
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            buildConfigField("int", "AUTH_EMULATOR_PORT", benchmarkEmulatorPort("auth").toString())
            buildConfigField("int", "FIRESTORE_EMULATOR_PORT", benchmarkEmulatorPort("firestore").toString())
        }
    }

    testOptions {
        // RenameTest reads the merged manifest and string resources.
        unitTests.isIncludeAndroidResources = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // M1-24 (LANG-02): the per-app language picker (Android 13+) offers the languages of values/ and values-da/.
    androidResources {
        generateLocaleConfig = true
    }

    lint {
        warningsAsErrors = true
        abortOnError = true
        checkDependencies = true
        // Missing Danish (or English) strings fail the build.
        error += "MissingTranslation"
        // Dependency freshness is handled by Dependabot, not by failing PRs.
        disable += // justified: dependency freshness is Dependabot's job
            setOf(
                "GradleDependency",
                "NewerVersionAvailable",
                "AndroidGradlePluginVersion",
            )
    }
}

// M1-30 (M1.md section 1): the real google-services.json is never committed; the owner keeps it at app/ (M1-O1). Without
// it every variant gets a demo-tally stand-in with dummy values under build/ (GoogleServicesConfigTest checks which).
val googleServicesStandIn =
    !file("google-services.json").exists() && fileTree("src") { include("*/google-services.json") }.isEmpty

// M2-42: the benchmark build always takes the stand-in (the emulator suite's project, demo-tally) and is never refused.
val standInBuildType = "benchmark"

abstract class GoogleServicesStandIn : DefaultTask() {
    @get:Input abstract val packageName: Property<String>

    @get:OutputFile abstract val jsonFile: RegularFileProperty

    @TaskAction
    fun write() {
        val client =
            """{"client_info": {"mobilesdk_app_id": "1:000000000000:android:0000000000000000", """ +
                """"android_client_info": {"package_name": "${packageName.get()}"}}, """ +
                // M1-66: a web client (type 3), so the plugin generates default_web_client_id as a real config would.
                """"oauth_client": [{"client_id": "000000000000-stand-in.apps.googleusercontent.com", """ +
                """"client_type": 3}], "api_key": [{"current_key": "stand-in-not-a-key"}], "services": {}}"""
        jsonFile.get().asFile.writeText(
            """{"project_info": {"project_number": "000000000000", "project_id": "demo-tally"}, """ +
                """"client": [$client], "configuration_version": "1"}""",
        )
    }
}

// PR 304 R1-02: packaging a non-debug variant with the stand-in fails unless -Ptally.allowStandInRelease=true (M1-33's
// CI smoke build); compiling release (Kover) still works. Tested by scripts/test_google_services_release_gate.py.
val allowStandInRelease = providers.gradleProperty("tally.allowStandInRelease").orNull == "true"

abstract class RefuseGoogleServicesStandIn : DefaultTask() {
    @get:Input abstract val variantName: Property<String>

    @TaskAction
    fun refuse(): Unit =
        throw GradleException(
            "The ${variantName.get()} build has no google-services.json and would ship the demo-tally stand-in. " +
                "Add the real app/google-services.json (M1-O1), or pass -Ptally.allowStandInRelease=true " +
                "for a CI smoke build (M1-33).",
        )
}

// Runs after the plugin's own onVariants callback, so this replaces its search paths. One stand-in per variant: the
// plugin looks for a client with exactly the variant's application id.
androidComponents.onVariants { variant ->
    if (googleServicesStandIn || variant.buildType == standInBuildType) {
        val name = variant.name.replaceFirstChar(Char::uppercase)
        val standIn =
            tasks.register<GoogleServicesStandIn>("googleServicesStandIn$name") {
                packageName.set(variant.applicationId)
                jsonFile.set(
                    layout.buildDirectory.file("google-services-stand-in/${variant.name}/google-services.json"),
                )
            }
        tasks.named<GoogleServicesTask>("process${name}GoogleServices") {
            dependsOn(standIn)
            googleServicesJsonFiles.set(standIn.map { listOf(it.jsonFile.get().asFile) })
        }
        if (variant.buildType != "debug" && variant.buildType != standInBuildType && !allowStandInRelease) {
            val refuse =
                tasks.register<RefuseGoogleServicesStandIn>("refuseGoogleServicesStandIn$name") {
                    variantName.set(variant.name)
                }
            tasks.matching { it.name == "package$name" || it.name == "package${name}Bundle" }.configureEach {
                dependsOn(refuse)
            }
        }
    }
}

// M1-26 (R5, PR 317 R1-03): the debug App Check provider must never ship. It is only a debugImplementation dependency;
// this fails every release build when it is on the release runtime classpath anyway. The self-test property puts it
// there to prove the check fails (scripts/test_google_services_release_gate.py).
if (providers.gradleProperty("tally.selfTestDebugAppCheckInRelease").orNull == "true") {
    dependencies.add("releaseImplementation", libs.firebase.appcheck.debug)
}

abstract class CheckNoDebugAppCheckInRelease : DefaultTask() {
    @get:Input abstract val releaseModules: ListProperty<String>

    @TaskAction
    fun check() {
        val found = releaseModules.get().filter { it == "com.google.firebase:firebase-appcheck-debug" }
        if (found.isNotEmpty()) {
            throw GradleException(
                "com.google.firebase:firebase-appcheck-debug is on the release runtime classpath " +
                    "(M1-26, R5).",
            )
        }
    }
}

val checkNoDebugAppCheckInRelease by tasks.registering(CheckNoDebugAppCheckInRelease::class) {
    releaseModules.set(
        configurations
            .named("releaseRuntimeClasspath")
            .flatMap { it.incoming.resolutionResult.rootComponent }
            .map { root ->
                val seen = mutableSetOf<ResolvedComponentResult>()
                val pending = ArrayDeque(listOf(root))
                while (pending.isNotEmpty()) {
                    val next = pending.removeFirst()
                    if (seen.add(next)) {
                        val dependencies = next.dependencies.filterIsInstance<ResolvedDependencyResult>()
                        pending.addAll(dependencies.map { it.selected })
                    }
                }
                seen.mapNotNull { it.moduleVersion?.let { id -> "${id.group}:${id.name}" } }
            },
    )
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkNoDebugAppCheckInRelease) }

if (uploadKeystore != null && uploadKeystorePassword != null) {
    val checkUploadKey by tasks.registering(CheckUploadKey::class) {
        keystore.set(uploadKeystore)
        password.set(uploadKeystorePassword)
        alias.set(uploadKeyAlias)
    }
    tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkUploadKey) }
}

// Issue 213: Robolectric downloads its android-all jar at test runtime unless it is told where the jar is, and the
// test JVM blocks the network (core/testing). So Gradle resolves the jar (verified by gradle/verification-metadata.xml)
// and copies it to a directory, and every test JVM runs Robolectric offline from there. A missing jar fails the test.
val robolectricAndroidAll by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

val robolectricAndroidAllDir = layout.buildDirectory.dir("robolectric-android-all")

val syncRobolectricAndroidAll by tasks.registering(Sync::class) {
    from(robolectricAndroidAll)
    into(robolectricAndroidAllDir)
}

class RobolectricOfflineArgs(
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) val dependencyDir: Provider<Directory>,
    @get:Input val targetSdk: Int,
) : CommandLineArgumentProvider {
    override fun asArguments() =
        listOf(
            "-Drobolectric.offline=true",
            "-Drobolectric.dependency.dir=${dependencyDir.get().asFile.absolutePath}",
            // RobolectricUnderNetworkBlockTest checks that Robolectric's SDK level (robolectric.properties) follows it.
            "-Dtally.targetSdk=$targetSdk",
        )
}

// The tokens file is an input by content (an edited token re-runs the test) and its absolute path stays out of the cache key.
class TokensArgs(
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) val tokensFile: RegularFile,
) : CommandLineArgumentProvider {
    override fun asArguments() = listOf("-Dtally.tokensFile=${tokensFile.asFile.absolutePath}")
}

// PR 368 R1-01: ManifestSurfaceTest pins the merged release manifest, the one that ships. Release unit tests are off, so
// every test task gets its path; the provider carries the merge task, and the file is an input by content.
class ReleaseManifestArgs(
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) val manifest: Provider<RegularFile>,
) : CommandLineArgumentProvider {
    override fun asArguments() = listOf("-Dtally.releaseManifest=${manifest.get().asFile.absolutePath}")
}

// PR 381 (owner decision 7127528405): KoverExclusionsTest judges the Kover filters below on the app's classes, as the
// total report applies them (koverVerify's: the common filters and any total block's). It gets every set (R1-01), each
// value ending with a comma, so one blank value is not an empty set.
class KoverExclusionArgs(
    @get:Input val sets: Provider<Map<String, Set<String>>>,
) : CommandLineArgumentProvider {
    override fun asArguments() =
        sets.get().map { (set, values) -> "-Dtally.kover.$set=${values.joinToString("") { "$it," }}" }
}

val koverFilterSets =
    objects.mapProperty<String, Set<String>>().apply {
        val filters = kover.reports.total.filters
        mapOf("excludes" to filters.excludes, "includes" to filters.includes).forEach { (kind, filter) ->
            put("$kind.classes", filter.classes)
            put("$kind.annotatedBy", filter.annotatedBy)
            put("$kind.inheritedFrom", filter.inheritedFrom)
            put("$kind.projects", filter.projects)
        }
    }

androidComponents.onVariants(androidComponents.selector().withBuildType("release")) { variant ->
    val manifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
    tasks.withType<Test>().configureEach { jvmArgumentProviders.add(ReleaseManifestArgs(manifest)) }
}

tasks.withType<Test>().configureEach {
    // M1-03: the goldens are an input, or a test task that is UP-TO-DATE (or cached) after a golden changed would let
    // `scripts/screenshots.sh verify` pass without comparing anything. A file tree, not dir(..): a missing directory
    // is then an empty input instead of a validation error. scripts/check_screenshots.py checks this line.
    inputs
        .files(fileTree("src/test/screenshots"))
        .withPropertyName("screenshotGoldens")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // M2-113 (issue 1207 T-01): ScreenCoverageTest reads the emulator tests and CrashReportingPrivacyTest the other modules' sources through
    // relative Files Gradle cannot see. scripts/check_build_guards.py check 7 fails a test that reads a path no input names.
    inputs
        .files(
            fileTree(isolated.rootProject.projectDirectory) {
                include(
                    "app/src/androidTest/**",
                    "core/data/src/**",
                    "core/domain/src/**",
                    "core/testing/src/**",
                    "core/testing-android/src/**",
                    "processdeath/src/**",
                )
            },
        ).withPropertyName("readSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // M1-04: ThemeTokensTest reads design/tokens.json; see TokensArgs. scripts/check_screenshots.py checks this wiring.
    jvmArgumentProviders.add(
        TokensArgs(isolated.rootProject.projectDirectory.file("design/tokens.json")),
    )
    dependsOn(syncRobolectricAndroidAll)
    jvmArgumentProviders.add(
        RobolectricOfflineArgs(robolectricAndroidAllDir, checkNotNull(android.defaultConfig.targetSdk)),
    )
    jvmArgumentProviders.add(KoverExclusionArgs(koverFilterSets))
}

// A JUnit 4 test with no result XML was silently skipped: fail the build (issue #212).
val gateScript =
    isolated.rootProject.projectDirectory
        .file("scripts/check_test_results.py")
        .asFile.path
val gateSources =
    layout.projectDirectory
        .dir("src/test")
        .asFile.path
val gateResults =
    layout.buildDirectory
        .dir("test-results/testDebugUnitTest")
        .get()
        .asFile.path
// A filtered run (--tests, or one class from the IDE) runs a subset on purpose, so the gate does not apply.
val filteredTestRun =
    gradle.startParameter.taskRequests.any { request ->
        request.args.any { it == "--tests" || it.startsWith("--tests=") }
    }
val checkUnitTestResults by tasks.registering(Exec::class) {
    commandLine(
        listOf("python3", "-I", gateScript, gateSources, gateResults) +
            listOfNotNull("--filtered".takeIf { filteredTestRun }),
    )
}

tasks.withType<Test>().configureEach {
    systemProperty("tally.googleServicesStandIn", googleServicesStandIn)
    if (name == "testDebugUnitTest") finalizedBy(checkUnitTestResults)
}

dependencies {
    implementation(project(":core:domain"))
    // M1-66: :core:data ships in the app, Firebase and Credential Manager with it (the Hilt bindings are M1-88).
    implementation(project(":core:data"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    // M2-26: the last-opened times (L18) in an app-private DataStore.
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.appcheck)
    // M1-122: Crashlytics only, off until the user opts in (privacy Q3); no Analytics.
    implementation(libs.firebase.crashlytics)
    // M1-26 (R5): Play Integrity in release, the debug provider in debug builds; neither is enforced yet (MO-O1).
    releaseImplementation(libs.firebase.appcheck.playintegrity)
    debugImplementation(libs.firebase.appcheck.debug)
    // M2-42: the benchmark build points Auth at the emulator suite itself (src/benchmark); Firestore goes through core/data.
    "benchmarkImplementation"(libs.firebase.auth)
    // M2-49.5: the QR code of the TOTP setup (Apache-2.0, owner decision on #733); encoding only, drawn by Compose.
    implementation(libs.zxing.core)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    // Hilt's processor reads Kotlin metadata only up to the kotlin-metadata-jvm it brings (google/dagger#5415).
    // A constraint raises that version to the compiler's and adds nothing where no processor uses it.
    // Remove it once the catalog's Hilt brings a version that reads this Kotlin.
    constraints {
        ksp(libs.kotlin.metadata.jvm)
        kspTest(libs.kotlin.metadata.jvm)
        kspAndroidTest(libs.kotlin.metadata.jvm)
    }
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.junit4)
    testImplementation(libs.kotest.assertions)
    testImplementation(libs.hilt.android.testing)
    // M1-66: CredentialManagerGoogleCredentialsTest builds Google ID token credentials and reads the requests.
    testImplementation(libs.googleid)
    // M2-153: SectionWiringTest builds core/data's FirestoreHouseholdStart with nobody signed in.
    testImplementation(libs.firebase.auth)
    testImplementation(libs.firebase.firestore)
    kspTest(libs.hilt.compiler)
    testRuntimeOnly(libs.junit.vintage.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.robolectric)
    testImplementation(libs.asm)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.espresso.core)
    robolectricAndroidAll(libs.robolectric.android.all)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.compose.ui.test.junit4.accessibility)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.espresso.intents)
    // M2-50.3: the flow tests' harness, Hilt's test application and the emulator REST helpers (never shipped).
    androidTestImplementation(libs.hilt.android.testing)
    kspAndroidTest(libs.hilt.compiler)
    androidTestImplementation(libs.firebase.auth)
    androidTestImplementation(libs.firebase.firestore)
    androidTestImplementation(project(":core:testing-android"))
    androidTestImplementation(project(":core:testing"))
}

kover {
    reports {
        filters {
            excludes {
                // UI is covered by Compose UI tests and screenshot tests, not by JVM line coverage.
                annotatedBy("androidx.compose.runtime.Composable", "androidx.compose.ui.tooling.preview.Preview")
                // Preview code too (PLAN section 4): the classes that only feed a preview its states.
                inheritedFrom( // justified: preview data only, never shipped logic
                    "androidx.compose.ui.tooling.preview.PreviewParameterProvider",
                )
                // Android entry points and generated classes have no JVM-testable logic.
                classes(
                    "dk.bjarkebjarke.tally.MainActivity",
                    "dk.bjarkebjarke.tally.R",
                    "dk.bjarkebjarke.tally.R$*",
                    "*ComposableSingletons*",
                )
                // M1-30: Hilt's generated injectors, factories and aggregation markers; AppGraphTest checks the graph instead.
                classes( // justified: Hilt-generated code holds no hand-written logic
                    "dk.bjarkebjarke.tally.Hilt_*",
                    "dk.bjarkebjarke.tally.*_Factory",
                    "dk.bjarkebjarke.tally.*_GeneratedInjector",
                    "hilt_aggregated_deps.*",
                    "dagger.hilt.internal.aggregatedroot.codegen.*",
                )
                // Owner decisions 7127528405, 7129260438: what Dagger generates, its factories' nested holders too.
                annotatedBy("dagger.internal.DaggerGenerated") // justified: generated by Dagger, no hand-written logic
                classes("dk.bjarkebjarke.tally.*Factory\$InstanceHolder") // justified: generated by Dagger, no marker
            }
        }
        verify {
            rule("app line coverage") {
                minBound(80)
            }
        }
    }
}
