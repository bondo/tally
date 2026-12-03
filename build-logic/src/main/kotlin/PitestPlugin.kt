import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.gradle.process.CommandLineArgumentProvider

/** The settings of the module's PIT run (same names the gradle-pitest-plugin block used, M1-05). */
abstract class PitestExtension {
    abstract val targetClasses: ListProperty<String>
    abstract val targetTests: ListProperty<String>
    abstract val mutators: ListProperty<String>
    abstract val mutationThreshold: Property<Int>
    abstract val outputFormats: ListProperty<String>
    abstract val timestampedReports: Property<Boolean>
}

/** The PIT command line, built from the extension and the module's own source sets (no other project is read). */
internal abstract class PitestArguments : CommandLineArgumentProvider {
    @get:Input abstract val targetClasses: ListProperty<String>

    @get:Input abstract val targetTests: ListProperty<String>

    @get:Input abstract val mutators: ListProperty<String>

    @get:Input abstract val mutationThreshold: Property<Int>

    @get:Input abstract val outputFormats: ListProperty<String>

    @get:Input abstract val timestampedReports: Property<Boolean>

    @get:Classpath abstract val classpath: ConfigurableFileCollection

    /** The module's main classes: the only code PIT mutates (targetClasses can also match the test classes). */
    @get:Classpath abstract val mutableCode: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirs: ConfigurableFileCollection

    @get:Internal abstract val reportDir: DirectoryProperty

    override fun asArguments(): Iterable<String> =
        listOf(
            "--reportDir=${reportDir.get().asFile}",
            "--targetClasses=${targetClasses.get().joinToString(",")}",
            "--targetTests=${targetTests.get().joinToString(",")}",
            "--sourceDirs=${sourceDirs.files.filter { it.exists() }.joinToString(",")}",
            "--classPath=${classpath.files.joinToString(",")}",
            "--mutableCodePaths=${mutableCode.files.joinToString(",")}",
            "--mutators=${mutators.get().joinToString(",")}",
            "--outputFormats=${outputFormats.get().joinToString(",")}",
            "--timestampedReports=${timestampedReports.get()}",
            "--mutationThreshold=${mutationThreshold.get()}",
            "--testPlugin=junit5",
            "--threads=$THREADS",
        )

    private companion object {
        const val THREADS = 4
    }
}

/**
 * tally.pitest (M1-124): PIT mutation testing as a task of the module that applies it, on the module's own classes and
 * test runtime classpath. gradle-pitest-plugin 1.19.0 reads rootProject.buildscript when it creates its task, which
 * Gradle's isolated projects mode rejects (M1-98), and it has no switch for that. PIT itself (pitest-command-line and
 * the JUnit 5 plugin, in the version catalog) runs in its own JVM; the task fails the build when the mutation score
 * is below mutationThreshold. The module configures the `pitest { }` block; scripts/check_pit_config.py pins it.
 * Tested by scripts/test_pit_task.py.
 */
class PitestPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val extension = target.extensions.create("pitest", PitestExtension::class.java)
        extension.timestampedReports.convention(false)
        val libs = target.extensions.getByType<VersionCatalogsExtension>().named("libs")
        val tool =
            target.configurations.create("pitest") {
                isCanBeConsumed = false
                isCanBeResolved = true
                description = "PIT and its JUnit 5 plugin: the classpath of the PIT JVM, not of the module"
            }
        tool.dependencies.add(target.dependencies.create(libs.findLibrary("pitest-command-line").get().get()))
        tool.dependencies.add(target.dependencies.create(libs.findLibrary("pitest-junit5-plugin").get().get()))
        val sourceSets = target.extensions.getByType<JavaPluginExtension>().sourceSets
        val reportDir = target.layout.buildDirectory.dir("reports/pitest")
        target.tasks.register<JavaExec>("pitest") {
            group = "verification"
            description = "Runs PIT mutation testing on this module and fails below the mutation threshold"
            classpath(tool)
            mainClass.set("org.pitest.mutationtest.commandline.MutationCoverageReport")
            val arguments = target.objects.newInstance(PitestArguments::class.java)
            arguments.targetClasses.set(extension.targetClasses)
            arguments.targetTests.set(extension.targetTests)
            arguments.mutators.set(extension.mutators)
            arguments.mutationThreshold.set(extension.mutationThreshold)
            arguments.outputFormats.set(extension.outputFormats)
            arguments.timestampedReports.set(extension.timestampedReports)
            arguments.classpath.from(sourceSets.getByName("test").runtimeClasspath)
            arguments.mutableCode.from(sourceSets.getByName("main").output.classesDirs)
            arguments.sourceDirs.from(sourceSets.getByName("main").allSource.sourceDirectories)
            arguments.reportDir.set(reportDir)
            argumentProviders.add(arguments)
            outputs.dir(reportDir)
        }
    }
}
