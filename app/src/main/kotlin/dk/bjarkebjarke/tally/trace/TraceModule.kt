package dk.bjarkebjarke.tally.trace

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** M2-153: the startup sections (M2-41) go to the system trace. */
@Module
@InstallIn(SingletonComponent::class)
object TraceModule {
    @Provides
    fun sectionTracer(): SectionTracer = AndroidSectionTracer
}
