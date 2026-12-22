package dk.bjarkebjarke.tally.trace

import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.TallyApplication
import dk.bjarkebjarke.tally.data.household.FirestoreHouseholdStart
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.testing.FakeHouseholdNameStore
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowTrace

// trace: M2-153

/** M2-153 (#759): the sections outside the start's view model, under the names the trace is read by. */
@RunWith(RobolectricTestRunner::class)
class SectionWiringTest {
    private val tracer = RecordingSectionTracer()

    /** Nobody signed in: each call answers false inside its section, without reaching Firestore. */
    private fun signedOutStart(): FirestoreHouseholdStart {
        FirebaseApp.initializeApp(RuntimeEnvironment.getApplication())
        val auth = FirebaseAuth.getInstance()
        auth.currentUser.shouldBeNull()
        val session = FirestoreSession { error("no Firestore for a signed-out call") }
        return FirestoreHouseholdStart(session, auth, FakeHouseholdNameStore(), tracer)
    }

    @Test
    fun removedMarkersAreTracedOncePerCall() {
        val start = signedOutStart()
        runBlocking { start.deleteRemovedMarkers("me", "home") shouldBe false }
        tracer.names shouldBe listOf("begin selfHeal:markers", "end selfHeal:markers")
    }

    @Test
    fun ownInvitesAreTracedOncePerCall() {
        val start = signedOutStart()
        runBlocking { start.deleteOwnInvites("me", "home") shouldBe false }
        tracer.names shouldBe listOf("begin selfHeal:invites", "end selfHeal:invites")
    }

    /** The real application (the manifest's) has run onCreate by now, on the graph's own tracer: the system trace. */
    @Test
    fun applicationStartIsTracedOnceAndClosed() {
        val app = RuntimeEnvironment.getApplication() as TallyApplication
        app.sections shouldBeSameInstanceAs AndroidSectionTracer
        ShadowTrace.getPreviousAsyncSections().count { it.sectionName == "app:onCreate" } shouldBe 1
        ShadowTrace.getCurrentAsyncSections().count { it.sectionName == "app:onCreate" } shouldBe 0
    }
}
