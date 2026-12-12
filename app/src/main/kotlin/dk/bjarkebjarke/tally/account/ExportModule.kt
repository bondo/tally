package dk.bjarkebjarke.tally.account

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dk.bjarkebjarke.tally.data.list.FirestoreExportSource
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.connectivity.Connectivity
import dk.bjarkebjarke.tally.domain.export.DataExport
import dk.bjarkebjarke.tally.domain.export.ExportSource
import java.time.Instant

/** M2-28: the export over the app's Firestore session. */
@Module
@InstallIn(SingletonComponent::class)
object ExportModule {
    @Provides
    fun exportSource(session: FirestoreSession): ExportSource = FirestoreExportSource(session)

    @Provides
    fun dataExport(
        connectivity: Connectivity,
        source: ExportSource,
    ): DataExport = DataExport(connectivity, source, Instant::now)
}
