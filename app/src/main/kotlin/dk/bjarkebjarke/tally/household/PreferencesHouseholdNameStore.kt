package dk.bjarkebjarke.tally.household

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.content.edit
import dk.bjarkebjarke.tally.domain.household.HouseholdNameCopy
import dk.bjarkebjarke.tally.domain.household.HouseholdNameStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

private const val FILE = "household_name"
private const val HOUSEHOLD_ID = "householdId"
private const val NAME = "name"

/**
 * The household-name copy (PLAN 3.1 HH-06 household name) in app-private preferences, which survive a restart but not
 * a reinstall. Reads and writes run on [io]: the household screen collects on Main.
 */
class PreferencesHouseholdNameStore(
    context: Context,
    private val io: CoroutineDispatcher,
) : HouseholdNameStore {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override suspend fun copy(): HouseholdNameCopy? =
        withContext(io) {
            val householdId = prefs.getString(HOUSEHOLD_ID, null)
            val name = prefs.getString(NAME, null)
            if (householdId == null || name == null) null else HouseholdNameCopy(householdId, name)
        }

    /** Both fields in one commit, so the copy never pairs one household's id with another's name. */
    override suspend fun save(copy: HouseholdNameCopy) =
        withContext(io) {
            prefs.edit {
                putString(HOUSEHOLD_ID, copy.householdId)
                putString(NAME, copy.name)
            }
        }

    /** A commit, not an apply: the sign-out fails when the file could not be written (M1-186). */
    @SuppressLint("UseKtx") // justified: the KTX edit drops the commit result that the sign-out needs
    override suspend fun delete(): Boolean = withContext(io) { prefs.edit().clear().commit() }
}
