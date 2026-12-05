package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.account.ProfileRepository
import dk.bjarkebjarke.tally.domain.account.Renaming

/**
 * A [ProfileRepository] (M1-136) that keeps each saved name in [saved], and appends "saveName" to [steps]; each
 * rename's name goes to [renamed] and it ends as [renaming].
 */
class FakeProfileRepository(
    val steps: MutableList<String> = mutableListOf(),
) : ProfileRepository {
    val saved = mutableListOf<String>()
    val renamed = mutableListOf<String>()
    var renaming: Renaming = Renaming.Renamed

    override suspend fun saveName(name: String) {
        steps += "saveName"
        saved += name
    }

    override suspend fun rename(name: String): Renaming {
        renamed += name
        return renaming
    }
}
