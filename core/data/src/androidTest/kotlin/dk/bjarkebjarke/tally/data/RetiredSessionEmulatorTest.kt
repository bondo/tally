package dk.bjarkebjarke.tally.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dk.bjarkebjarke.tally.data.household.HouseholdsEmulatorFixture
import kotlinx.coroutines.isActive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

// trace: M2-391

/**
 * M2-391 (#1772): the tests' sessions share the files of their app. A session of a test that has ended must not get an
 * instance on them: it would open them while a later test's clear deletes them (`SQLITE_READONLY_DBMOVED`).
 */
@RunWith(AndroidJUnit4::class)
class RetiredSessionEmulatorTest {
    private val on = HouseholdsEmulatorFixture()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun aSessionOfARunningTestGetsItsSharedAppAlsoAfterAClear() {
        on.setUp()
        try {
            val phone2 = SecondPhone(on)
            on.emulatorTest {
                for ((session, app) in listOf(on.session to shared(), phone2.session to second())) {
                    assertEquals(app, session.firestore().app.name)
                    check(session.clear())
                    assertEquals(app, session.firestore().app.name)
                }
            }
        } finally {
            on.tearDown()
        }
    }

    @Test
    fun afterTheTearDownTheFixturesSessionGetsNoInstanceOnTheSharedFiles() {
        on.setUp()
        val session = on.session
        on.tearDown()

        assertNotEquals(shared(), session.firestore().app.name)
        assertFalse("a leftover coroutine can still start", session.settling.isActive)
    }

    @Test
    fun afterTheTearDownASecondPhonesSessionGetsNoInstanceOnTheSharedFiles() {
        on.setUp()
        val session = SecondPhone(on).session
        session.firestore() // it holds the shared instance: the tear-down has to take it away too
        on.tearDown()

        assertNotEquals(second(), session.firestore().app.name)
        assertFalse("a leftover coroutine can still start", session.settling.isActive)
    }

    private fun shared() = FirebaseEmulator.app(context).name

    private fun second() = FirebaseEmulator.secondApp(context).name
}
