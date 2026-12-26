package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ChangeLogs
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import dk.bjarkebjarke.tally.domain.list.StepMark

/** [ChangeLogs] over memory, not written yet. */
class FakeChangeLogs(
    override val creator: String = "sam",
    override val member: String = "anna",
) : ChangeLogWorld {
    override fun logs(uid: String): ChangeLogs = TODO()

    override suspend fun share(): Unit = TODO()

    override suspend fun stopSharing(): Unit = TODO()

    override suspend fun leave(): Unit = TODO()

    override suspend fun comeBack(): Unit = TODO()

    override suspend fun readOnly(): Unit = TODO()

    override suspend fun write(
        uid: String,
        what: LoggedWhat,
        itemName: String?,
        mark: StepMark?,
    ): Unit = TODO()
}
