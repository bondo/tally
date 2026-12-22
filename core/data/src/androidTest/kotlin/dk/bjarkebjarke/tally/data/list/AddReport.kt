package dk.bjarkebjarke.tally.data.list

import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.list.ItemAdd

/** The failure message of an [add] to [listId] on the phone of [session] that did not answer Added (#1258). */
internal fun addReport(
    add: ItemAdd,
    session: FirestoreSession,
    auth: FirebaseAuth,
    listId: String,
): String = "$add, list $listId (${session.javaClass.simpleName}, ${auth.app.name})"
