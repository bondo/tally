package dk.bjarkebjarke.tally.data

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import dk.bjarkebjarke.tally.testing.android.AuthDropReport
import dk.bjarkebjarke.tally.testing.android.EmulatorRest
import dk.bjarkebjarke.tally.testing.android.SlowLink
import java.util.UUID

/**
 * The Firebase emulators of the `ui` job (`firebase emulators:exec --only auth,firestore`, project `demo-tally`) on the
 * host, which an Android emulator reaches as 10.0.2.2. No Google Services plugin: tests build their own [FirebaseApp].
 */
object FirebaseEmulator {
    const val HOST = EmulatorRest.HOST
    const val AUTH_PORT = EmulatorRest.AUTH_PORT
    const val FIRESTORE_PORT = EmulatorRest.FIRESTORE_PORT
    const val PROJECT_ID = EmulatorRest.PROJECT_ID
    private const val API_KEY = "fake-api-key"

    private const val APP_NAME = "emulators"
    private const val SECOND_APP_NAME = "second"
    private const val UNREACHABLE_APP_NAME = "unreachable"
    private const val UNREACHABLE_PORT = 1
    private const val SLOW_APP_NAME = "slow"
    private const val RETIRED_APP_NAME = "retired"
    private const val LOOPBACK = "127.0.0.1"
    private const val RULES_FILE = "firestore.rules"
    private const val ALLOW_ALL_RULES =
        "rules_version = '2'; service cloud.firestore { match /databases/{db}/documents " +
            "{ match /{doc=**} { allow read, write: if true; } } }"
    private const val ITEMS_UNREADABLE_RULES =
        "rules_version = '2'; service cloud.firestore { match /databases/{db}/documents { match /lists/{l} " +
            "{ allow read, write: if true; match /items/{i} { allow write: if true; } } } }"
    private const val SUBCOLLECTIONS_UNREADABLE_RULES =
        "rules_version = '2'; service cloud.firestore { match /databases/{db}/documents " +
            "{ match /{top}/{id} { allow read, write: if true; } } }"
    private const val ORDER_UNREADABLE_RULES =
        "rules_version = '2'; service cloud.firestore { match /databases/{db}/documents { match /{top}/{id} " +
            "{ allow read, write: if true; match /items/{i} { allow read, write: if true; } } } }"
    private const val WRITES_DENIED_RULES =
        "rules_version = '2'; service cloud.firestore { match /databases/{db}/documents " +
            "{ match /{doc=**} { allow read: if true; allow write: if false; } } }"

    /**
     * The one [FirebaseApp] of the test process, pointed at both emulators. Shared and never deleted: Firebase Auth
     * keeps the first app it saw in a static, so an app deleted after one test breaks Auth in every later test.
     */
    @Synchronized
    fun app(context: Context): FirebaseApp {
        val existing = FirebaseApp.getApps(context).firstOrNull { it.name == APP_NAME }
        if (existing != null) return existing
        val app =
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions
                    .Builder()
                    .setProjectId(PROJECT_ID)
                    .setApplicationId("1:1:android:0")
                    .setApiKey(API_KEY)
                    .build(),
                APP_NAME,
            )
        auth(app)
        firestore(app)
        return app
    }

    /** A second phone (M2-21.1): its own app, Auth user, Firestore copy and write queue; never deleted, as [app]. */
    @Synchronized
    fun secondApp(context: Context): FirebaseApp {
        val existing = FirebaseApp.getApps(context).firstOrNull { it.name == SECOND_APP_NAME }
        if (existing != null) return existing
        val app = FirebaseApp.initializeApp(context, app(context).options, SECOND_APP_NAME)
        auth(app)
        firestore(app)
        return app
    }

    /** [app]'s Auth on the emulator; its token changes tell [AuthDropReport] when Auth last answered (#1209). */
    private fun auth(app: FirebaseApp) {
        val auth = FirebaseAuth.getInstance(app)
        auth.useEmulator(HOST, AUTH_PORT)
        val onToken = AuthDropReport.SHARED.tokenListener()
        auth.addIdTokenListener(FirebaseAuth.IdTokenListener { onToken(it.currentUser != null) })
    }

    private val configuredFirestore = mutableMapOf<String, FirebaseFirestore>()

    /**
     * [app]'s Firestore, pointed at the emulator. A sign-out terminates the instance (M1-14 step 2) and `getInstance`
     * then makes a new one, so each new instance is pointed at the emulator here before anything uses it; one per app.
     */
    @Synchronized
    fun firestore(app: FirebaseApp): FirebaseFirestore {
        val instance = FirebaseFirestore.getInstance(app)
        if (instance !== configuredFirestore[app.name]) {
            instance.useEmulator(HOST, FIRESTORE_PORT)
            configuredFirestore[app.name] = instance
        }
        return instance
    }

    /**
     * A phone on a slow link (M2-166): its own app, with Auth on the emulator and Firestore pointed at [port] on this
     * device, where a [SlowLink] forwards to the emulator. A new app per call, never deleted, as [app], so its name is
     * not the port, which a later link can get again.
     */
    @Synchronized
    fun slowApp(
        context: Context,
        port: Int,
    ): FirebaseApp {
        val app = FirebaseApp.initializeApp(context, app(context).options, "$SLOW_APP_NAME-${UUID.randomUUID()}")
        auth(app)
        FirebaseFirestore.getInstance(app).useEmulator(LOOPBACK, port)
        return app
    }

    /**
     * For a session of a test that has ended ([TestSessions]): a new app's instance, so it shares no files, pointed at
     * the port nothing listens on, so it reaches no server.
     */
    fun retiredFirestore(app: FirebaseApp): FirebaseFirestore {
        val name = "$RETIRED_APP_NAME-${UUID.randomUUID()}"
        val throwaway = FirebaseApp.initializeApp(app.applicationContext, app.options, name)
        return FirebaseFirestore.getInstance(throwaway).also { it.useEmulator(HOST, UNREACHABLE_PORT) }
    }

    private var configuredUnreachable: FirebaseFirestore? = null

    /**
     * A Firestore that cannot reach its server, as a phone with no connection: its own app, pointed at a port nothing
     * listens on. `disableNetwork()` is not that: it stops the listen and write streams only, and a transaction's
     * commit is a call of its own that still reaches the emulator.
     */
    @Synchronized
    fun unreachableFirestore(context: Context): FirebaseFirestore {
        val existing = FirebaseApp.getApps(context).firstOrNull { it.name == UNREACHABLE_APP_NAME }
        val app =
            existing
                ?: FirebaseApp.initializeApp(context, app(context).options, UNREACHABLE_APP_NAME)
        val instance = FirebaseFirestore.getInstance(app)
        if (instance !== configuredUnreachable) {
            instance.useEmulator(HOST, UNREACHABLE_PORT)
            configuredUnreachable = instance
        }
        return instance
    }

    /** Replaces the Firestore emulator's rules with allow-all ones, for a test of the plumbing and not of the rules. */
    fun loadAllowAllRules() = EmulatorRest.putRules(ALLOW_ALL_RULES)

    /** Replaces the rules with ones under which lists are read and written and items written, but no item is read. */
    fun loadItemsUnreadableRules() = EmulatorRest.putRules(ITEMS_UNREADABLE_RULES)

    /** Replaces the rules with ones under which top-level docs (users, lists) are open and nothing below them is. */
    fun loadSubcollectionsUnreadableRules() = EmulatorRest.putRules(SUBCOLLECTIONS_UNREADABLE_RULES)

    /** Rules that let anyone read lists and their items, but no list's order document (M2-270.7.1). */
    fun loadOrderUnreadableRules() = EmulatorRest.putRules(ORDER_UNREADABLE_RULES)

    /** Replaces the rules with ones under which everything is read and nothing written. */
    fun loadWritesDeniedRules() = EmulatorRest.putRules(WRITES_DENIED_RULES)

    /** Puts back the project's own rules (`firebase/firestore.rules`, synced into the test APK's assets). */
    fun restoreProjectRules() = EmulatorRest.putRules(projectRules())

    /**
     * M2-79: the project's rules made stricter, as a rules change deployed while a phone's writes were queued offline
     * would: an item name of at most [SHORT_ITEM_NAME] code points, not 200 (L1). Fails when the rules no longer hold
     * the item name limit it changes.
     */
    fun loadShortItemNameRules() {
        val rules = projectRules()
        check(ITEM_NAME_LIMIT in rules) { "firestore.rules has no item name limit $ITEM_NAME_LIMIT" }
        EmulatorRest.putRules(rules.replace(ITEM_NAME_LIMIT, "'(?s).{1,$SHORT_ITEM_NAME}'"))
    }

    /** M2-128.2: as [loadShortItemNameRules], for a list name: at most [SHORT_ITEM_NAME] code points, not 80 (L1). */
    fun loadShortListNameRules() {
        val rules = projectRules().also { check(LIST_NAME_LIMIT in it) { "firestore.rules has no $LIST_NAME_LIMIT" } }
        EmulatorRest.putRules(rules.replace(LIST_NAME_LIMIT, "'(?s).{1,$SHORT_ITEM_NAME}'"))
    }

    /** The longest item name [loadShortItemNameRules] lets through. */
    const val SHORT_ITEM_NAME = 20
    private const val ITEM_NAME_LIMIT = "'(?s).{1,200}'"
    private const val LIST_NAME_LIMIT = "'(?s).{1,80}'"

    private fun projectRules(): String {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        return assets.open(RULES_FILE).bufferedReader().use { it.readText() }
    }
}
