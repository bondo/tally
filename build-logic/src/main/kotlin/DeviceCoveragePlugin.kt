import com.android.build.api.artifact.ScopedArtifact
import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import com.android.build.api.variant.ScopedArtifacts
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.file.Directory
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Internal
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.gradle.testing.jacoco.plugins.JacocoPluginExtension
import org.gradle.testing.jacoco.tasks.JacocoReport
import javax.inject.Inject

/** The classes AGP built for the variant. Internal: JacocoReport.classDirectories, which holds them, is the input. */
abstract class DeviceCoverageReport : JacocoReport() {
    @get:Internal
    abstract val classJars: ListProperty<RegularFile>

    @get:Internal
    abstract val classDirs: ListProperty<Directory>

    @get:Inject
    abstract val archives: ArchiveOperations
}

/**
 * tally.device.coverage (M2-149.1): one JaCoCo report of an Android library's JVM and emulator tests
 * together, which Kover cannot make (it does not measure code that runs on a device).
 * Only with -Ptally.deviceCoverage=true, which CI's ui job passes: without it the build is not
 * instrumented and gets no task and no JaCoCo dependency. The report merges the JVM tests with every *.ec under
 * build/outputs/code_coverage/, in any folder, and needs no connected run in its own build, so split emulator jobs
 * can hand their files to one joining job. Then `python3 -I scripts/coverage_impact.py --device` checks the floor; it
 * wants the files of CI's two halves in code_coverage/data-1/ and data-2/ (M2-260.3).
 */
class DeviceCoveragePlugin : Plugin<Project> {
    override fun apply(target: Project) {
        if (target.providers.gradleProperty("tally.deviceCoverage").orNull != "true") return
        target.pluginManager.withPlugin("com.android.library") { target.collectDeviceCoverage() }
    }

    private fun Project.collectDeviceCoverage() {
        val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
        val jacoco = libs.findVersion("jacoco").get().requiredVersion
        pluginManager.apply("jacoco")
        extensions.configure<JacocoPluginExtension> { toolVersion = jacoco }
        extensions.configure<LibraryExtension> {
            testCoverage.jacocoVersion = jacoco
            buildTypes.getByName("debug") {
                enableAndroidTestCoverage = true
                enableUnitTestCoverage = true
            }
        }
        // After the emulator tests: beside them the JVM tests share the CPU, and a failure before them stops them.
        val jvmTests = tasks.matching { it.name == "testDebugUnitTest" }
        jvmTests.configureEach { mustRunAfter("connectedDebugAndroidTest") }
        val components = extensions.getByType<LibraryAndroidComponentsExtension>()
        components.onVariants(components.selector().withBuildType("debug")) { variant ->
            val report =
                tasks.register<DeviceCoverageReport>("deviceCoverageReport") {
                    group = "verification"
                    description = "JaCoCo report of the debug JVM and emulator tests together."
                    dependsOn("testDebugUnitTest")
                    mustRunAfter("connectedDebugAndroidTest")
                    executionData.from(
                        fileTree(layout.buildDirectory.dir("outputs")) {
                            include("unit_test_code_coverage/debugUnitTest/*.exec", "code_coverage/**/*.ec")
                        },
                    )
                    val zips = archives
                    classDirectories.from(classDirs, classJars.map { jars -> jars.map { zips.zipTree(it) } })
                    reports.xml.required.set(true)
                    reports.xml.outputLocation.set(
                        layout.buildDirectory.file("reports/tally/device-coverage/report.xml"),
                    )
                    reports.html.required.set(false)
                }
            variant.artifacts
                .forScope(ScopedArtifacts.Scope.PROJECT)
                .use(report)
                .toGet(ScopedArtifact.CLASSES, DeviceCoverageReport::classJars, DeviceCoverageReport::classDirs)
        }
    }
}
