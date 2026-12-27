import com.android.build.api.dsl.CommonExtension
import com.android.build.api.dsl.Lint
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.junitplatform.JUnitPlatformOptions
import org.gradle.kotlin.dsl.apply
import org.gradle.kotlin.dsl.assign
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmCompilerOptions
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

// The one copy of the settings every module shares (#217 item 1). Each module's own checkWarningsAsErrors and
// checkJdkRelease (ModuleChecks.kt) check the result for every compile task.

private const val COMPILE_SDK = 37
private const val COMPILE_SDK_MINOR = 1
private const val MIN_SDK = 26
private const val JDK_RELEASE = 17
private const val TEST_SUPPORT = ":core:testing"
private const val SPI = "-Djava.nio.channels.spi"
private const val BLOCKING = "dk.bjarkebjarke.tally.testing.Blocking"
private const val TEST_SETTINGS = "must run on the JUnit Platform with failOnNoDiscoveredTests on (M1-68)"

// M2-119: JUnit only warns about a test it skips (a @Test function that returns a value) unless warnings are critical.
private const val CRITICAL_SEVERITY = "junit.platform.discovery.issue.severity.critical"
private const val SEVERITY = "WARNING"
private const val DISCOVERY_SETTINGS = "must fail on JUnit discovery warnings (M2-119)"

/**
 * The test-support modules: they run only on the host JDK (21), never on Android, and use its newer API on purpose
 * (:core:testing blocks the network through java.net.spi.InetAddressResolver, JDK 18). The one list (PR 349 R1-01):
 * only these may apply tally.jvm.testsupport, every module's checkJdkRelease keeps them out of its non-test
 * configurations, and they get no checkJavaApiLevel.
 */
internal object TestSupportModules {
    val paths: Set<String> = setOf(TEST_SUPPORT)
}

/** Java and Kotlin 17, warnings as errors (M0.5-09), the test-JVM network block and the module's own checks. */
internal fun Project.configureKotlinModule(
    compilerOptions: KotlinJvmCompilerOptions,
    jdkRelease: Boolean = false,
    unitTests: Boolean = true,
) {
    pluginManager.apply(DependencyFloorsPlugin::class)
    // On the extension, as before: these are the conventions of every compile task of the module.
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
    compilerOptions.allWarningsAsErrors.set(true)
    // Every test JVM blocks network access (core/testing: NoNetwork). NIO sockets need the JDK's selector provider
    // replaced, which is only possible through a system property read when the JVM first needs one.
    tasks.withType<Test>().configureEach {
        // The :core:testing network block is a JUnit Platform listener; a test task that discovers zero tests fails.
        useJUnitPlatform()
        failOnNoDiscoveredTests.set(true)
        systemProperty(CRITICAL_SEVERITY, SEVERITY)
        jvmArgs(
            "--add-exports=java.base/sun.nio.ch=ALL-UNNAMED",
            "$SPI.SelectorProvider=${BLOCKING}SelectorProvider",
            "$SPI.AsynchronousChannelProvider=${BLOCKING}AsynchronousChannelProvider",
        )
    }
    // #217 item 3: the flags above name classes of :core:testing, so every test classpath gets it, here and only here
    // (check_build_guards.py check 4 flags a module that adds it again; check_ui_emulators.py reads this line).
    // M2-64: a com.android.test module (tally.android.test) has no unit-test source set,
    // so neither the test-support dependency nor the test-settings check applies to it.
    if (unitTests) {
        if (path != TEST_SUPPORT) {
            dependencies.add("testImplementation", dependencies.project(mapOf("path" to TEST_SUPPORT)))
        }
        registerTestSettingsCheck()
    }
    registerModuleChecks(jdkRelease, TestSupportModules.paths, unitTests)
}

/**
 * M1-68 (PR 320 R2-01): checkTestSettings reads the settings every Test task of this module ends up with, after
 * the module build file and any later configuration, and every Test task depends on it.
 * M2-119: it also reads whether each of them fails on JUnit discovery warnings.
 * Tested by scripts/test_test_settings_gate.py.
 */
private fun Project.registerTestSettingsCheck() {
    val testTasks = provider { tasks.withType<Test>().map { it.path } }
    val offenders =
        provider {
            tasks
                .withType<Test>()
                .filter { it.options !is JUnitPlatformOptions || !it.failOnNoDiscoveredTests.getOrElse(false) }
                .map { it.path }
        }
    val lenient =
        provider {
            tasks
                .withType<Test>()
                .filter { it.systemProperties[CRITICAL_SEVERITY] != SEVERITY }
                .map { it.path }
        }
    val check =
        tasks.register("checkTestSettings") {
            group = "verification"
            description = "Fails if a Test task here is not on the JUnit Platform with failOnNoDiscoveredTests on."
            description += " It also fails if one does not fail on JUnit discovery warnings (M2-119)."
            inputs.property("testTasks", testTasks)
            inputs.property("offenders", offenders)
            inputs.property("lenient", lenient)
            doLast {
                check(testTasks.get().isNotEmpty()) { "checkTestSettings found no Test tasks; the check is broken" }
                check(offenders.get().isEmpty()) { "Test tasks $TEST_SETTINGS: ${offenders.get().joinToString()}" }
                check(lenient.get().isEmpty()) { "Test tasks $DISCOVERY_SETTINGS: ${lenient.get().joinToString()}" }
            }
        }
    tasks.withType<Test>().configureEach { dependsOn(check) }
}

/** A Kotlin JVM module: the shared settings, detekt with the project config, and (unless test support) lint, JDK 17. */
internal fun Project.configureJvmModule(jdkRelease: Boolean) {
    pluginManager.apply("org.jetbrains.kotlin.jvm")
    pluginManager.apply("dev.detekt")
    extensions.configure<JavaPluginExtension> {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    configureKotlinModule(extensions.getByType<KotlinJvmProjectExtension>().compilerOptions, jdkRelease)
    extensions.configure<dev.detekt.gradle.extensions.DetektExtension> {
        // Type-resolved tasks (detektMain, detektTest); the root task covers all sources without types. Since
        // detekt 2 many rules (LongParameterList, UnusedPrivate*, ...) run only with type resolution.
        buildUponDefaultConfig = true
        config.setFrom(isolated.rootProject.projectDirectory.file("config/detekt/detekt.yml"))
    }
    val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
    dependencies.add("detektPlugins", libs.findLibrary("compose-rules-detekt").get())
    // Issue 211: JVM modules compile against the JDK 17 API, not the JDK 21 one the build runs on (checkJdkRelease).
    // Test-support modules run only on the host JDK and use its newer API on purpose.
    if (jdkRelease) {
        // M2-382.3: without it lint skips the module as an external dependency; :app:lintDebug reaches it.
        pluginManager.apply("com.android.lint")
        extensions.configure<Lint> {
            warningsAsErrors = true
            abortOnError = true
        }
        val kotlinCompiles = tasks.withType<KotlinCompilationTask<*>>()
        kotlinCompiles.configureEach { compilerOptions.freeCompilerArgs.add("-Xjdk-release=$JDK_RELEASE") }
        tasks.withType<JavaCompile>().configureEach { options.release.set(JDK_RELEASE) }
    }
}

/** An Android module (application or library): compileSdk, minSdk, Java 17 and the shared Kotlin settings. */
internal fun Project.configureAndroidModule(pluginId: String) {
    pluginManager.apply(pluginId)
    extensions.configure<CommonExtension> {
        compileSdk {
            version = release(COMPILE_SDK) { minorApiLevel = COMPILE_SDK_MINOR }
        }
        defaultConfig.minSdk = MIN_SDK
        defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        compileOptions.sourceCompatibility = JavaVersion.VERSION_17
        compileOptions.targetCompatibility = JavaVersion.VERSION_17
    }
    pluginManager.apply("dev.detekt")
    extensions.configure<dev.detekt.gradle.extensions.DetektExtension> {
        // Type-resolved tasks for the Android module too (detektMain, detektTest, detektDebugAndroidTest).
        buildUponDefaultConfig = true
        config.setFrom(isolated.rootProject.projectDirectory.file("config/detekt/detekt.yml"))
    }
    val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
    dependencies.add("detektPlugins", libs.findLibrary("compose-rules-detekt").get())
    configureKotlinModule(
        extensions.getByType<KotlinAndroidProjectExtension>().compilerOptions,
        unitTests = pluginId != "com.android.test",
    )
    if (pluginId == "com.android.application") registerJavaApiLevelInputs()
}
