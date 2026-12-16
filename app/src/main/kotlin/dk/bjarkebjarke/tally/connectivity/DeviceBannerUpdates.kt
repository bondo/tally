package dk.bjarkebjarke.tally.connectivity

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.connectivity.BannerState
import dk.bjarkebjarke.tally.domain.connectivity.BannerUpdates
import dk.bjarkebjarke.tally.domain.connectivity.ConnectivityUpdates
import dk.bjarkebjarke.tally.domain.connectivity.bannerState
import dk.bjarkebjarke.tally.domain.list.UnsentUpdates
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

/** The one place the phone's connection and its unsent changes become a bar (SYNC-01, M2-35.1). */
class DeviceBannerUpdates
    @Inject
    constructor(
        private val connectivity: ConnectivityUpdates,
        private val unsent: UnsentUpdates,
    ) : BannerUpdates {
        override fun updates(): Flow<BannerState> = bannerState(connectivity.updates(), unsent.updates())
    }

@Module
@InstallIn(SingletonComponent::class)
interface BannerModule {
    @Binds
    fun bannerUpdates(implementation: DeviceBannerUpdates): BannerUpdates

    @Binds
    fun unsentUpdates(implementation: FirestoreSession): UnsentUpdates
}
