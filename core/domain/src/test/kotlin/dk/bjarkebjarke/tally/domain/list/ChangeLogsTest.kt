package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.testing.FakeChangeLogs
import dk.bjarkebjarke.tally.testing.changeLogContract
import io.kotest.core.spec.style.FunSpec
import kotlinx.coroutines.test.runTest

// trace: M3-24.4 LIST-08.1 LIST-08.2 LIST-08.3 LIST-08.5 LIST-08.7
// trace: M3-24.4.4 LIST-08.3 LIST-08.7 LIST-08.8
// trace: M3-24.4.3 LIST-08.1 LIST-08.2 LIST-08.3 LIST-08.4 LIST-08.6 LIST-08.9 LIST-08.10 LIST-08.11 LIST-08.12

/** The contract of the port of the log of changes on [FakeChangeLogs], which the screen's tests use. */
class ChangeLogsTest :
    FunSpec({
        changeLogContract.forEach { (name, case) ->
            test(name) { runTest { FakeChangeLogs().case() } }
        }
    })
