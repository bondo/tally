package dk.bjarkebjarke.tally

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.firebase.firestore.FirebaseFirestore

/**
 * M2-360.3 (#1651), the benchmark build only: takes Firestore offline in the running app when `:processdeath` asks by
 * `am broadcast`. Cutting the emulator's network instead can leave a later connect on that emulator unanswered. The
 * next process is online again. Only the shell may send it (`DUMP`); the result is `RESULT_OK` once it is offline.
 */
class FirestoreOfflineReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val pending = goAsync()
        FirebaseFirestore.getInstance().disableNetwork().addOnCompleteListener { task ->
            if (task.isSuccessful) pending.resultCode = Activity.RESULT_OK
            pending.finish()
        }
    }
}
