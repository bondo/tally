package dk.bjarkebjarke.tally.testing

import dk.bjarkebjarke.tally.domain.account.ProfileRepository

/** A [ProfileRepository] (M1-136) that keeps each saved name in [saved], and appends "saveName" to [steps]. */
class FakeProfileRepository(
    val steps: MutableList<String> = mutableListOf(),
) : ProfileRepository {
    val saved = mutableListOf<String>()

    override suspend fun saveName(name: String) {
        steps += "saveName"
        saved += name
    }
}
