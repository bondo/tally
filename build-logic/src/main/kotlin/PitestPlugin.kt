import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.gradle.process.CommandLineArgumentProvider
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64

/**
 * True when [file] has the shape PIT 1.22 writes: a line with the number of classes, that many Base64 lines of a
 * Java-serialized ClassHistory, then one of an IdResult per result (none is fine). PIT reads the first line with
 * Long.parseLong, a missing line as null and a line of the other kind with a cast, and none of these failures is
 * caught, so a damaged cache entry would fail the whole run instead of starting a full one. Whether the objects
 * themselves can be read is not checked (that failure is an IOException that PIT catches and logs).
 */
fun looksLikePitHistory(file: File): Boolean =
    try {
        file.isFile &&
            file.useLines { lines ->
                val all = lines.iterator()
                val count = if (all.hasNext()) all.next().toLongOrNull() else null
                count != null && count >= 0 && hasKindsInOrder(all, count)
            }
    } catch (_: IllegalArgumentException) {
        false // a line that is not Base64
    } catch (_: IOException) {
        false
    }

/** The Gradle property `i/n` that makes a run mutate one part of the classes (M2-309); without it, every class. */
private const val PART_PROPERTY = "tally.pitest.part"

/**
 * Part [part] (`i/n`, i from 1 to n) of the classes under [classDirs] that [globs] match, as PIT class globs: each
 * outer class and its nested classes. The classes [weights] names are dealt first, heaviest first, each to the
 * part with the least weight so far (M2-390); every other class goes to the part its outer name hashes to, so a new
 * class without a weight moves no other one. The n parts share no class and miss none. Java specifies
 * String.hashCode: every runner makes the same parts.
 */
private fun classesOfPart(
    part: String,
    classDirs: Iterable<File>,
    globs: List<String>,
    weights: Map<String, Int>,
): List<String> {
    val numbers = Regex("([0-9]{1,3})/([0-9]{1,3})").matchEntire(part)?.destructured
    val (index, count) = numbers?.let { (i, n) -> i.toInt() to n.toInt() } ?: (0 to 0)
    require(index in 1..count) { "$PART_PROPERTY must be i/n with i from 1 to n, not '$part'" }
    val wanted = globs.map { glob -> Regex(glob.split("*").joinToString(".*") { Regex.escape(it) }) }
    val names =
        classDirs
            .flatMap { root ->
                root
                    .walkTopDown()
                    .filter { it.isFile && it.extension == "class" }
                    .map {
                        it
                            .relativeTo(root)
                            .invariantSeparatorsPath
                            .removeSuffix(".class")
                            .replace('/', '.')
                    }.toList()
            }.filter { name -> wanted.any { it.matches(name) } }
            .map { it.substringBefore('$') }
            .toSortedSet()
            .let { outer ->
                val dealt = dealByWeight(outer, weights, count)
                outer.filter { (dealt[it] ?: it.hashCode().mod(count)) == index - 1 }
            }
    require(
        names.isNotEmpty(),
    ) { "$PART_PROPERTY=$part has no class to mutate: PIT would pass without testing anything" }
    return names.flatMap { listOf(it, "$it$*") }
}

/** The part (from 0) of each weighted class of [names]: heaviest first (ties by name) to the lightest part so far. */
private fun dealByWeight(
    names: Set<String>,
    weights: Map<String, Int>,
    count: Int,
): Map<String, Int> {
    require(weights.values.all { it > 0 }) { "partWeights: every weight must be positive, not $weights" }
    // A warning, not a failure: a renamed class only unbalances the parts. println, as CI runs Gradle with -q.
    (weights.keys - names).forEach { println("partWeights: no class $it") }
    val load = LongArray(count)
    return names
        .filter { it in weights }
        .sortedWith(compareByDescending<String> { weights.getValue(it) }.thenBy { it })
        .associateWith { name ->
            val lightest = load.indices.minBy { load[it] }
            load[lightest] += weights.getValue(name).toLong()
            lightest
        }
}

private fun hasKindsInOrder(
    lines: Iterator<String>,
    classCount: Long,
): Boolean {
    var seen = 0L
    for (line in lines) {
        val kind = if (seen < classCount) CLASS_HISTORY else ID_RESULT
        val text = String(Base64.getDecoder().decode(line), Charsets.ISO_8859_1)
        if (!text.startsWith(SERIALIZATION_MAGIC) || kind !in text) return false
        seen++
    }
    return seen >= classCount // fewer lines than the count says: a cut file
}

private const val SERIALIZATION_MAGIC = "\u00AC\u00ED"
private const val CLASS_HISTORY = "org.pitest.mutationtest.ClassHistory"
private const val ID_RESULT = "ObjectOutputStreamHistory\$IdResult"

/** The settings of the module's PIT run (same names the gradle-pitest-plugin block used, M1-05). */
abstract class PitestExtension {
    abstract val targetClasses: ListProperty<String>

    /** Measured costs of the slow classes (outer names), so that the parts of a split run take about as long. */
    abstract val partWeights: MapProperty<String, Int>
    abstract val targetTests: ListProperty<String>
    abstract val mutators: ListProperty<String>
    abstract val mutationThreshold: Property<Int>
    abstract val outputFormats: ListProperty<String>
    abstract val timestampedReports: Property<Boolean>
}

/** The PIT command line, built from the extension and the module's own source sets (no other project is read). */
internal abstract class PitestArguments : CommandLineArgumentProvider {
    @get:Input abstract val targetClasses: ListProperty<String>

    @get:Input @get:Optional
    abstract val part: Property<String>

    @get:Input abstract val partWeights: MapProperty<String, Int>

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

    /** PIT's own history of mutation results (M1-213.4); a pull request reads it, and every run writes it. */
    @get:Internal abstract val historyFile: RegularFileProperty

    /** True on a GitHub pull request run: only there are results of unchanged classes and tests reused. */
    @get:Input abstract val reuseHistory: Property<Boolean>

    /**
     * The module's compiled test classes. PIT reuses a killed or timed-out result while the killing test's own class is
     * unchanged, but Kotest runs each test body as a lambda class of its own, so weakening a body would go unseen: the
     * history is read only while these classes are byte for byte those of the run that wrote it (R1-01).
     */
    @get:Internal abstract val testClasses: ConfigurableFileCollection

    /**
     * Our own PIT plugin (M2-390.3). It decides which tests run and how long each may take, so a history is read
     * only while its classes and service file are those of that run too.
     */
    @get:Internal abstract val ownPlugin: ConfigurableFileCollection

    private var historyInput: File? = null

    /** First action: decides which history PIT reads, and withdraws the trust in the file PIT is about to rewrite. */
    fun prepareHistory() {
        val file = historyFile.get().asFile
        val trust = trustFile(file)
        val same = trust.isFile && trust.readText() == trustHash()
        val trusted = reuseHistory.get() && same && looksLikePitHistory(file)
        historyInput = if (trusted) file else null
        trust.delete()
    }

    /** Last action of the task: only a run that passed makes its history trusted, for its test classes and plugin. */
    fun trustHistory() {
        trustFile(historyFile.get().asFile).writeText(trustHash())
    }

    private fun trustFile(history: File) = File(history.parentFile, "history.tests.sha256")

    private fun trustHash(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val roots = testClasses.files.sortedBy { it.path } + ownPlugin.files.sortedBy { it.path }
        for (root in roots.filter { it.isDirectory }) {
            val files = root.walkTopDown().filter { it.isFile }
            for ((path, file) in files.associateBy { it.relativeTo(root).invariantSeparatorsPath }.toSortedMap()) {
                digest.update(path.toByteArray())
                digest.update(file.readBytes())
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    override fun asArguments(): Iterable<String> =
        listOf(
            "--reportDir=${reportDir.get().asFile}",
            "--targetClasses=${mutatedClasses().joinToString(",")}",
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
            "--mutationUnitSize=$UNIT_SIZE",
            "--historyOutputLocation=${historyFile.get().asFile}",
        ) + historyInput()

    /** Every class of targetClasses, or one part of them ([PART_PROPERTY]). */
    private fun mutatedClasses(): List<String> =
        part.orNull?.let { classesOfPart(it, mutableCode.files, targetClasses.get(), partWeights.get()) }
            ?: targetClasses.get()

    /** The history prepareHistory chose, if any: on a pull request, tests unchanged, in the shape PIT reads. */
    private fun historyInput(): List<String> = historyInput?.let { listOf("--historyInputLocation=$it") }.orEmpty()

    private companion object {
        const val THREADS = 4

        /** M2-390.1: PIT puts a whole class in one unit by default, so one thread ran all of the slowest. */
        const val UNIT_SIZE = 20
    }
}

/**
 * tally.pitest (M1-124): PIT mutation testing as a task of the module that applies it, on the module's own classes and
 * test runtime classpath. gradle-pitest-plugin 1.19.0 reads rootProject.buildscript when it creates its task, which
 * Gradle's isolated projects mode rejects (M1-98), and it has no switch for that. PIT itself (pitest-command-line and
 * the JUnit 5 plugin, in the version catalog) runs in its own JVM; the task fails the build when the mutation score
 * is below mutationThreshold. The module configures the `pitest { }` block; scripts/check_pit_config.py pins it.
 * Each Kotest spec runs once per mutant (M2-390.3, build-logic/src/pitPlugin).
 * With -Ptally.pitest.part=i/n a run mutates one part of the classes and holds the threshold on that part (M2-309).
 * The module's partWeights balance the parts (M2-390).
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
        // M2-390.3: our own PIT plugin, compiled against PIT alone; not in a source set, so no coverage counts it.
        val ownPlugin =
            target.isolated.rootProject.projectDirectory
                .dir("build-logic/src/pitPlugin")
        val ownPluginClasses =
            target.tasks.register<JavaCompile>("pitestPlugin") {
                source(ownPlugin.dir("java"))
                classpath = tool
                destinationDirectory.set(target.layout.buildDirectory.dir("pitest-plugin"))
            }
        val ownPluginFiles =
            target.files(
                ownPluginClasses.flatMap { it.destinationDirectory },
                ownPlugin.dir("resources"),
            )
        target.tasks.register<JavaExec>("pitest") {
            group = "verification"
            description = "Runs PIT mutation testing on this module and fails below the mutation threshold"
            classpath(tool, ownPluginFiles)
            mainClass.set("org.pitest.mutationtest.commandline.MutationCoverageReport")
            val arguments = target.objects.newInstance(PitestArguments::class.java)
            arguments.targetClasses.set(extension.targetClasses)
            arguments.part.set(target.providers.gradleProperty(PART_PROPERTY))
            arguments.partWeights.set(extension.partWeights)
            arguments.targetTests.set(extension.targetTests)
            arguments.mutators.set(extension.mutators)
            arguments.mutationThreshold.set(extension.mutationThreshold)
            arguments.outputFormats.set(extension.outputFormats)
            arguments.timestampedReports.set(extension.timestampedReports)
            arguments.classpath.from(sourceSets.getByName("test").runtimeClasspath)
            arguments.mutableCode.from(sourceSets.getByName("main").output.classesDirs)
            arguments.sourceDirs.from(sourceSets.getByName("main").allSource.sourceDirectories)
            arguments.reportDir.set(reportDir)
            arguments.historyFile.set(target.layout.buildDirectory.file("pit-history/history.bin"))
            arguments.testClasses.from(sourceSets.getByName("test").output.classesDirs)
            arguments.ownPlugin.from(ownPluginFiles)
            // M1-213.4: CI sets GITHUB_EVENT_NAME; main (push) and local runs read no history: every mutant runs.
            val event = target.providers.environmentVariable("GITHUB_EVENT_NAME")
            arguments.reuseHistory.set(event.map { it == "pull_request" }.orElse(false))
            argumentProviders.add(arguments)
            outputs.dir(reportDir)
            doFirst { arguments.prepareHistory() }
            doLast { arguments.trustHistory() }
        }
    }
}
