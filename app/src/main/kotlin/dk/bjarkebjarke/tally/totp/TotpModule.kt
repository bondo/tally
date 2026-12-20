package dk.bjarkebjarke.tally.totp

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.data.session.FirebaseTotpMultiFactor
import dk.bjarkebjarke.tally.domain.session.TotpMultiFactor
import javax.inject.Singleton

/** The signed-in user's TOTP factor (M2-49.2); one instance, as it keeps the key of the last start for the code. */
@Module
@InstallIn(SingletonComponent::class)
object TotpModule {
    @Provides
    @Singleton
    fun totpMultiFactor(): TotpMultiFactor = FirebaseTotpMultiFactor()
}
