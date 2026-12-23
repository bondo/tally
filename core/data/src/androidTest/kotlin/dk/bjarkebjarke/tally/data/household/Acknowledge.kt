package dk.bjarkebjarke.tally.data.household

import dk.bjarkebjarke.tally.domain.household.SelfHealNotices
import kotlinx.coroutines.flow.first

/** OK on the notice shown, if any. */
internal suspend fun SelfHealNotices.acknowledge() {
    pending().first()?.let { acknowledge(it) }
}
