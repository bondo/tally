package dk.bjarkebjarke.tally.secondfactor

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.data.session.PendingSecondFactor
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.session.SecondFactor
import dk.bjarkebjarke.tally.domain.session.SecondFactorResolver
import javax.inject.Singleton

/** The code screen (wireframe 31) checks the code, then the connection, then asks the resolver (M2-49.3.3). */
@Module
@InstallIn(SingletonComponent::class)
object SecondFactorModule {
    /** One for the app, so a code finishes the sign-in or re-auth that waits, however it began. */
    @Provides
    @Singleton
    fun pendingSecondFactor(): PendingSecondFactor = PendingSecondFactor()

    @Provides
    fun secondFactor(
        connectivity: Connectivity,
        resolver: SecondFactorResolver,
    ): SecondFactor = SecondFactor(connectivity, resolver)
}
