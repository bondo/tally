package dk.bjarkebjarke.tally

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.FirebaseAppCheck
import dagger.hilt.android.HiltAndroidApp
import dk.bjarkebjarke.tally.account.PreferencesCrashReports
import javax.inject.Inject

/** M1-30: the root of the Hilt graph (checklist section 1: dependency injection with Hilt). */
@HiltAndroidApp
class TallyApplication : Application() {
    @Inject
    lateinit var appCheckFactory: AppCheckProviderFactory

    @Inject
    lateinit var crashReports: PreferencesCrashReports

    @Inject
    lateinit var firebaseEndpoints: Set<@JvmSuppressWildcards FirebaseEndpoints>

    override fun onCreate() {
        super.onCreate()
        // M1-26: before any Firebase call; the graph picks the debug or the Play Integrity factory per build type.
        // initializeApp is idempotent: the init provider did it in a running app, Robolectric has none.
        FirebaseApp.initializeApp(this)?.let {
            FirebaseAppCheck.getInstance(it).installAppCheckProviderFactory(appCheckFactory)
            // M2-42: the benchmark build's emulator suite, before any Auth or Firestore call; none in debug or release.
            firebaseEndpoints.forEach { endpoints -> endpoints.apply(it) }
            // M1-122: the manifest keeps Crashlytics off; it follows the stored "Send crash reports" choice from here.
            crashReports.applyStored()
        }
    }
}
