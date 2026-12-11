package dk.bjarkebjarke.tally

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.FirebaseAppCheck
import dagger.hilt.android.HiltAndroidApp
import dk.bjarkebjarke.tally.account.PreferencesCrashReports
import dk.bjarkebjarke.tally.trace.AndroidSectionTracer
import javax.inject.Inject

/** M1-30: the root of the Hilt graph (checklist section 1: dependency injection with Hilt). */
@HiltAndroidApp
class TallyApplication : TallyApplicationBase()

/**
 * M2-50.3: everything the application does at start, open so the flow tests' @CustomTestApplication (androidTest) runs
 * the
 * same App Check, endpoint and crash-report set-up as shipped.
 */
open class TallyApplicationBase : Application() {
    @Inject
    lateinit var appCheckFactory: AppCheckProviderFactory

    @Inject
    lateinit var crashReports: PreferencesCrashReports

    @Inject
    lateinit var firebaseEndpoints: Set<@JvmSuppressWildcards FirebaseEndpoints>

    override fun onCreate() {
        super.onCreate()
        // M2-41: the section is synchronous here, so no suspend block is needed.
        val cookie = 0
        AndroidSectionTracer.begin("app:onCreate", cookie)
        try {
            setUp()
        } finally {
            AndroidSectionTracer.end("app:onCreate", cookie)
        }
    }

    private fun setUp() = AppSetUp.run(this, appCheckFactory, crashReports, firebaseEndpoints)
}

/**
 * The application's start-up work (M1-26, M2-42, M1-122). M2-50.3: shared with the flow tests' harness, which runs it
 * once its
 * Hilt component exists (a test application cannot inject in onCreate: Hilt's test component is made per test).
 */
object AppSetUp {
    fun run(
        app: Application,
        appCheckFactory: AppCheckProviderFactory,
        crashReports: PreferencesCrashReports,
        firebaseEndpoints: Set<FirebaseEndpoints>,
    ) {
        // M1-26: before any Firebase call; the graph picks the debug or the Play Integrity factory per build type.
        // initializeApp is idempotent: the init provider did it in a running app, Robolectric has none.
        FirebaseApp.initializeApp(app)?.let {
            FirebaseAppCheck.getInstance(it).installAppCheckProviderFactory(appCheckFactory)
            // M2-42: the benchmark build's emulator suite, before any Auth or Firestore call; none in debug or release.
            firebaseEndpoints.forEach { endpoints -> endpoints.apply(it) }
            // M1-122: the manifest keeps Crashlytics off; it follows the stored "Send crash reports" choice from here.
            crashReports.applyStored()
        }
    }
}
