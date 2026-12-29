package dk.bjarkebjarke.tally.account

import android.annotation.SuppressLint
import android.app.Application
import android.os.Looper
import com.google.firebase.crashlytics.FirebaseCrashlytics
import dk.bjarkebjarke.tally.AppDispatchers
import dk.bjarkebjarke.tally.deleteFirebaseApps
import dk.bjarkebjarke.tally.freshFirebase
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

// trace: M2-398.2

private const val DEADLINE_NANOS = 10_000_000_000L

/**
 * The calls of [AccountModule]'s adapter on the real Crashlytics library: each is asserted by what the library then
 * holds or has on disk. Nothing is sent: unit tests have no network. The library holds the collection switch even
 * when it did not start; that it runs is shown by the report tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CrashlyticsSdkTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val crashHandler = Thread.getDefaultUncaughtExceptionHandler()

    private val crashlytics get() = FirebaseCrashlytics.getInstance()

    private fun crashReports() = AccountModule.preferencesCrashReports(app, AppDispatchers())

    @Before
    fun startFirebase() {
        ProfilingService.set()
        // Crashlytics hands an uncaught exception to the handler it found; with none it may end the test JVM.
        Thread.setDefaultUncaughtExceptionHandler { _, error -> error.printStackTrace() }
        freshFirebase(app)
    }

    @After
    fun stopFirebase() {
        deleteFirebaseApps(app)
        ProfilingService.unset()
        Thread.setDefaultUncaughtExceptionHandler(crashHandler)
    }

    @Test
    fun turningCollectionOnAndOffIsWhatTheLibraryThenHolds() {
        crashlytics.isCrashlyticsCollectionEnabled shouldBe false

        runBlocking { crashReports().setSending(true) }
        crashlytics.isCrashlyticsCollectionEnabled shouldBe true

        runBlocking { crashReports().setSending(false) }
        crashlytics.isCrashlyticsCollectionEnabled shouldBe false
    }

    @Test
    fun theStartUpTurnsCollectionOnForAStoredChoice() {
        runBlocking { crashReports().setSending(true) }
        crashlytics.setCrashlyticsCollectionEnabled(false)

        crashReports().applyStored()

        crashlytics.isCrashlyticsCollectionEnabled shouldBe true
    }

    @Test
    fun theStartUpDeletesAReportRecordedWhileCollectionWasOff() {
        leaveAnUnsentReport()

        crashReports().applyStored()

        awaitFiles("the report is deleted") { unsentReports().isEmpty() }
    }

    @Test
    fun turningCollectionOffDeletesAnUnsentReport() {
        leaveAnUnsentReport()

        runBlocking { crashReports().setSending(false) }

        awaitFiles("the report is deleted") { unsentReports().isEmpty() }
    }

    /** An event in one process, then a new one: the library makes a report of it, which waits to be sent or deleted. */
    private fun leaveAnUnsentReport() {
        crashlytics.recordException(IllegalStateException("recorded by the test"))
        awaitFiles("the event is written") { files("open-sessions").any { it.name.startsWith("event") } }

        freshFirebase(app)
        crashlytics.isCrashlyticsCollectionEnabled shouldBe false

        awaitFiles("the report is made") { unsentReports().isNotEmpty() }
        unsentReports() shouldHaveSize 1
    }

    private fun unsentReports() = files("reports") + files("priority-reports") + files("native-reports")

    private fun files(folder: String): List<File> =
        under(app.filesDir)
            .filter { it.path.contains(".crashlytics") && it.path.contains("/$folder/") }

    /** Not File.walk: it fails when the library deletes a folder under it. */
    private fun under(dir: File): List<File> =
        dir.listFiles().orEmpty().flatMap { if (it.isDirectory) under(it) else listOf(it) }

    private fun awaitFiles(
        what: String,
        done: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + DEADLINE_NANOS
        while (!done()) {
            check(System.nanoTime() < deadline) { "not in time: $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.yield()
        }
    }
}

/**
 * Crashlytics asks Android's ProfilingManager for heap dumps as it starts, and without the platform service behind it
 * the library does not start at all. Robolectric has none, so the test puts the platform's own hidden one there. This
 * is Android, not the library under test.
 */
@SuppressLint("PrivateApi") // justified: hidden platform service Robolectric does not register
private object ProfilingService {
    private val initializer = Class.forName("android.os.ProfilingFrameworkInitializer")
    private val manager = Class.forName("android.os.ProfilingServiceManager")

    private val field =
        initializer.declaredFields.single { it.type == manager }.apply { isAccessible = true }

    fun set() {
        unset()
        initializer
            .getMethod("setProfilingServiceManager", manager)
            .invoke(null, manager.getDeclaredConstructor().newInstance())
    }

    fun unset() = field.set(null, null)
}
