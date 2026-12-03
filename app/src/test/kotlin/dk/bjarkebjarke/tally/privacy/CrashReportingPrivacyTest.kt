package dk.bjarkebjarke.tally.privacy

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.File

/**
 * M1-122 (privacy Q3 and Q13): Crashlytics only, no Google Analytics, and the app never sets a user id or custom keys,
 * so a crash report holds no name, email address or list contents.
 */
class CrashReportingPrivacyTest {
    private fun loadable(name: String): Boolean =
        try {
            Class.forName(name, false, javaClass.classLoader)
            true
        } catch (_: ClassNotFoundException) {
            false
        }

    @Test
    fun theAnalyticsClassesAreNotOnTheClasspath() {
        listOf(
            "com.google.firebase.analytics.FirebaseAnalytics",
            "com.google.android.gms.measurement.AppMeasurement",
        ).filter(::loadable).shouldBeEmpty()
    }

    @Test
    fun theClasspathCheckSeesAClassThatIsThere() {
        loadable("java.lang.String") shouldBe true
        loadable("com.google.firebase.crashlytics.FirebaseCrashlytics") shouldBe true
        loadable("com.example.NoSuchClass") shouldBe false
    }

    @Test
    fun noSourceSetsAUserIdOrCustomKeys() {
        val roots =
            listOf(File("src/main")) +
                (File("..").resolve("core").listFiles().orEmpty()).map { it.resolve("src/main") }
        val sources =
            roots.filter { it.isDirectory }.flatMap {
                it
                    .walkTopDown()
                    .filter { f ->
                        f.extension == "kt"
                    }.toList()
            }
        (sources.size > 20) shouldBe true
        sources.filter { findsUserDataCalls(it.readText()) }.map { it.path }.shouldBeEmpty()
    }

    @Test
    fun theScanFindsTheCallsItLooksFor() {
        findsUserDataCalls("crashlytics.setUserId(uid)") shouldBe true
        findsUserDataCalls("FirebaseCrashlytics.getInstance().setCustomKey(\"a\", 1)") shouldBe true
        findsUserDataCalls("crashlytics\n    .setCustomKeys(keys)") shouldBe true
        findsUserDataCalls("val setUserIdLabel = 1") shouldBe false
        findsUserDataCalls("setCrashlyticsCollectionEnabled(true)") shouldBe false
        listOf("setUserId(", "setCustomKey(", "setCustomKeys(").map { findsUserDataCalls(it) } shouldContainExactly
            listOf(true, true, true)
    }

    private fun findsUserDataCalls(text: String): Boolean =
        Regex("""\bsetUserId\s*\(|\bsetCustomKeys?\s*\(""").containsMatchIn(text)
}
