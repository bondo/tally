package dk.bjarkebjarke.tally.data.account

import com.google.firebase.FirebaseException
import com.google.firebase.auth.FirebaseAuth
import dk.bjarkebjarke.tally.data.session.FirestoreSession
import dk.bjarkebjarke.tally.domain.account.AccountDeletion
import dk.bjarkebjarke.tally.domain.account.DeletionAnswer

/** [AccountDeletion] over Firebase Auth and Firestore (AUTH-04, M1-32.3); the bodies come with their tests. */
class FirebaseAccountDeletion(
    private val auth: FirebaseAuth,
    private val session: FirestoreSession,
) : AccountDeletion {
    override suspend fun reauthenticateWithGoogle(idToken: String): DeletionAnswer = DeletionAnswer.Failed

    override suspend fun hasOtherMembers(
        uid: String,
        householdId: String,
    ): Boolean? = null

    override suspend fun deleteUserDoc(uid: String): Boolean =
        session
            .firestore()
            .app.name
            .isEmpty()

    override suspend fun deleteAuthUser(): DeletionAnswer =
        auth.currentUser?.let { DeletionAnswer.Failed } ?: DeletionAnswer.Failed
}

/** Firebase's exception as a [DeletionAnswer]. */
internal fun deletionAnswer(failure: FirebaseException): DeletionAnswer =
    failure.message?.let { DeletionAnswer.Failed } ?: DeletionAnswer.Failed
