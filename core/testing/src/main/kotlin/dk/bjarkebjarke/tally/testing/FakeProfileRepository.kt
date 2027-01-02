package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.account.NameSaving
import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.domain.account.Renaming
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A [ProfileRepository] (M1-136) that keeps each saved name in [saved], and appends "saveName" to [steps]; a save ends
 * as [saving], which keeps nothing unless it is Queued. Each rename's name goes to [renamed] and it ends as [renaming];
 * [name] is the saved name, which a rename does not change unless [renameSaves] (a test sets either as the server
 * would). A set [renameGate] holds each rename until completed.
 */
class FakeProfileRepository(
    val steps: MutableList<String> = mutableListOf(),
) : ProfileRepository {
    val saved = mutableListOf<String>()
    var saving = NameSaving.Queued
    val renamed = mutableListOf<String>()
    var renaming: Renaming = Renaming.Renamed
    val name = MutableStateFlow<String?>(null)
    var renameSaves = false
    var renameGate: CompletableDeferred<Unit>? = null

    override suspend fun saveName(name: String): NameSaving {
        steps += "saveName"
        if (saving == NameSaving.Queued) saved += name
        return saving
    }

    /** As the server would: saves only while [name] is null, and as [saveName] only when it ends Queued. */
    override suspend fun saveNameIfNone(name: String) {
        steps += "saveNameIfNone"
        if (this.name.value == null && saving == NameSaving.Queued) saved += name
    }

    override suspend fun rename(name: String): Renaming {
        renamed += name
        renameGate?.await()
        if (renameSaves && renaming == Renaming.Renamed) this.name.value = name
        return renaming
    }

    override fun savedName(): Flow<String?> = name
}
