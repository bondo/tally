package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.list.ChangeLogs
import dk.bjarkebjarke.tally.domain.list.LoggedWhat
import dk.bjarkebjarke.tally.domain.list.OpenChangeLog
import java.time.ZoneId

/** Not written yet. */
class FakeChangeLogs : ChangeLogWorld {
    override val creator = "sam"
    override val member = "anna"

    override fun logs(uid: String): ChangeLogs =
        object : ChangeLogs {
            override fun open(
                listId: String,
                zone: ZoneId,
            ): OpenChangeLog = TODO()
        }

    override suspend fun share(): Unit = Unit

    override suspend fun stopSharing(): Unit = Unit

    override suspend fun leave(): Unit = Unit

    override suspend fun comeBack(): Unit = Unit

    override suspend fun readOnly(): Unit = Unit

    override suspend fun write(
        uid: String,
        what: LoggedWhat,
        itemName: String?,
    ): Unit = Unit

    override suspend fun unsent(
        uid: String,
        what: LoggedWhat,
        itemName: String?,
    ): ChangeLogWorld.Unsent = TODO()

    override suspend fun online(
        uid: String,
        online: Boolean,
    ): Unit = Unit

    override suspend fun failReads(
        uid: String,
        fail: Boolean,
    ): Unit = Unit
}
