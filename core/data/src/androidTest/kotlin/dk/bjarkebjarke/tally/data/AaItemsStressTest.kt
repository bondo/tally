package dk.bjarkebjarke.tally.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import dk.bjarkebjarke.tally.data.list.ItemsEmulatorTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** M2-85 diagnosis, deleted before the PR is ready: named to sort first, so the `ui` job's 7000 characters show it. */
@RunWith(AndroidJUnit4::class)
class AaItemsStressTest {
    private val items = ItemsEmulatorTest()

    @Before
    fun setUp() = items.setUp()

    @After
    fun tearDown() = items.tearDown()

    @Test fun stress1() = items.stress(RUNS)

    @Test fun stress2() = items.stress(RUNS)

    @Test fun stress3() = items.stress(RUNS)

    @Test fun stress4() = items.stress(RUNS)

    @Test fun stress5() = items.stress(RUNS)

    @Test fun stress6() = items.stress(RUNS)

    private companion object {
        const val RUNS = 20
    }
}
