package dk.bjarkebjarke.tally.household

import android.content.Context
import androidx.core.content.edit
import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

private const val FILE = "household_name"

/**
 * The household-name copy (PLAN 3.1 HH-06 household name) in app-private preferences, which survive a restart but not
 * a reinstall. Reads and writes run on [io]: the household screen collects on Main.
 */
class PreferencesHouseholdNameStore(
    context: Context,
    private val io: CoroutineDispatcher,
) : HouseholdNameStore {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override suspend fun copy(): HouseholdNameCopy? = withContext(io) { null } // red: test first

    override suspend fun save(copy: HouseholdNameCopy) = withContext(io) { prefs.edit { clear() } }
}
