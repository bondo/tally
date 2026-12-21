package dk.bjarkebjarke.tally.account

import android.content.ContentResolver
import android.net.Uri
import java.io.OutputStream

/** The chosen document as the export writes it. */
internal fun openForExport(
    resolver: ContentResolver,
    uri: Uri,
): OutputStream? = resolver.openOutputStream(uri)
