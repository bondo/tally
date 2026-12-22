package dk.bjarkebjarke.tally.account

import android.content.ContentResolver
import android.net.Uri
import java.io.OutputStream

/** The chosen document, emptied first: the default mode "w" may keep the end of a longer file that is replaced. */
internal fun openForExport(
    resolver: ContentResolver,
    uri: Uri,
): OutputStream? = resolver.openOutputStream(uri, "wt")
