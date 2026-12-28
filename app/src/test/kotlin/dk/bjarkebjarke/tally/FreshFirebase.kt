package dk.bjarkebjarke.tally

import android.app.Application
import com.google.firebase.FirebaseApp

/**
 * M2-398.2: a new Firebase app, so the library builds its components (Crashlytics, App Check) again, as in a new
 * process. An earlier test of the same JVM may have left one behind.
 */
fun freshFirebase(app: Application) {
    deleteFirebaseApps(app)
    checkNotNull(FirebaseApp.initializeApp(app)) { "no Firebase options in the test resources" }
}

fun deleteFirebaseApps(app: Application) = FirebaseApp.getApps(app).forEach { it.delete() }
