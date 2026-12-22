# Handoff: M2-173 (branch m2/start-list-deletes-173)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
The start-time list delete runs again after an offline start (#874) and no longer fails the self-heal's unshare (#873).

## Done
- #874: failing tests, then the fix, in the branch's first two commits. `Lists.finishDeletes` answers `FinishedDeletes`;
  `StartListDeletes` keeps its latch only for a complete run; `StartViewModel.foregrounded` hands the start's value on.
- #873: written and tested on #1263's head, not committed (it needs #1263's `ListUnshare.kt` and its test hook
  `duringTheUnshareOf`). Both patches are at the end of this file. The two new tests fail without the fix patch.

## Next (in order)
1. Once #1263 is on `main`: merge `origin/main` (merge commit), commit the test patch, then the fix patch.
2. `docs/PLAN.md` self-heal order (section 3.1, users/uid): one sentence for the retry. Then `scripts/verify.sh`, delete this file, push.
3. Refresh the PR body, post the WORKER-RESULT.

## Decisions made
- #874 follows the issue's suggestion (run again at the next home or notice). A warm start draws no new start value, so
  `foregrounded` hands it on; no connectivity listener.
- #873: Leave's first unshare already lists again in its own tries, so only the self-heal and Delete household change.

## Facts that save time
- `verify.sh` does not run the emulator androidTests. They ran in a throwaway worktree under Robolectric
  (`looperMode=INSTRUMENTATION_TEST`, the androidTest sources added to `:core:data`'s unit tests, `EmulatorRest.HOST` 127.0.0.1,
  the unit tests' network block off) against `firebase emulators:start --only auth,firestore --project demo-tally`.

## Test patch (#873)
```diff
--- a/core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/data/household/LeaveListsEmulatorTest.kt
+++ b/core/data/src/androidTest/kotlin/dk/bjarkebjarke/tally/data/household/LeaveListsEmulatorTest.kt
@@ -234,6 +234,42 @@
             assertNull(read("users/$ann")["householdId"])
         }
 
+    // trace: M2-173 HH-06.1
+    @Test
+    fun aListTheStartsResumeDeletesDuringTheSelfHealsUnshareDoesNotStopTheRestOfTheSelfHeal() =
+        fixture {
+            val home = withBob(bobShares = 3)
+            signIn("Ann")
+            softDelete(home.id)
+            signIn("Bob")
+            val deleted = duringTheUnshareOf(home.bobs.first()) { deleteAsTheResume(home.bobs.first()) }
+            heal(start) { it is HouseholdNotice.HouseholdDeleted }
+            deleted.await()
+            assertEquals(listOf(null, null), sharedWith(home.bobs.drop(1)))
+            assertFalse(read("households/${home.id}/members/${home.bob}").exists()) // P6
+            assertNull(read("users/${home.bob}")["householdId"])
+        }
+
+    // trace: M2-173
+    @Test
+    fun aListTheStartsResumeDeletesDuringTheOwnersUnshareDoesNotStopTheClearAfterADeleteHousehold() =
+        fixture {
+            val ann = signIn("Ann")
+            val home = member(households.create("Home"))
+            val anns = shared(2)
+            val deleted = duringTheUnshareOf(anns.first()) { deleteAsTheResume(anns.first()) }
+            assertEquals(Deletion.Deleted, households.deleteHousehold(home))
+            deleted.await()
+            assertEquals(listOf(null), sharedWith(anns.drop(1)))
+            assertNull(read("users/$ann")["householdId"])
+        }
+
+    /** The last step of a [FirestoreLists.finishDeletes] pass on [id], past the rules: the hook cannot use the phone. */
+    private fun deleteAsTheResume(id: String) {
+        val delete = JSONObject().put("delete", EmulatorRest.document("lists/$id"))
+        EmulatorRest.commitAsAdmin(delete, idempotent = true)
+    }
+
     /** Ann's household [id] with one list of hers ([anns]) and [bobs] of Bob's shared with it; Bob signed in. */
     private class Home(
         val id: String,
```

## Fix patch (#873)
```diff
--- a/core/data/src/main/kotlin/dk/bjarkebjarke/tally/data/list/ListUnshare.kt
+++ b/core/data/src/main/kotlin/dk/bjarkebjarke/tally/data/list/ListUnshare.kt
@@ -8,7 +8,7 @@
 import dk.bjarkebjarke.tally.data.shape.ListPayloads
 import dk.bjarkebjarke.tally.data.shape.toFirestore
 import dk.bjarkebjarke.tally.domain.household.UNSHARE_PAGE
-import dk.bjarkebjarke.tally.domain.household.writeTries
+import dk.bjarkebjarke.tally.domain.household.WRITE_ATTEMPTS
 import kotlinx.coroutines.tasks.await
 
 /**
@@ -18,7 +18,8 @@
  * users/{uid} self-heal order). Offline the list fails at once, so nothing is queued. A page queued when the connection
  * drops lands later, and an unshare again changes nothing, but nothing orders it before the self-heal's transactional
  * writes (P6, the clear), which go outside the write queue. Throws the first failure; the pages already sent stay
- * unshared, and a run again lists and unshares the rest.
+ * unshared, and a run again lists and unshares the rest. A list deleted after the query denies its whole page: see
+ * [unshareListsInTries].
  */
 internal suspend fun unshareListsOf(
     db: FirebaseFirestore,
@@ -44,19 +45,40 @@
 }
 
 /**
- * M2-147: [unshareListsOf] again after the Leave batch. Until it landed the leaver [uid] was a member of [householdId],
- * so their other phone could share a list after the first unshare; now the rules deny it. In [writeTries], as a list
- * deleted after the query denies its whole page. Best effort: nothing resumes it, so a list left shared stays so until
- * its creator stops sharing it. As the batch, a page sent while the connection drops is waited for.
+ * [unshareListsOf], listed and sent again when a page is denied, up to [WRITE_ATTEMPTS] tries (M2-173, #873): the list
+ * delete's resume runs beside the self-heal on this phone, and a list it deleted after the query needs no unshare but
+ * denies its whole page. Throws the last try's denial, and any other failure at once. The Leave's first unshare calls
+ * [unshareListsOf] itself, as its own tries hold it.
+ */
+internal suspend fun unshareListsInTries(
+    db: FirebaseFirestore,
+    uid: String,
+    householdId: String,
+) {
+    repeat(WRITE_ATTEMPTS - 1) {
+        try {
+            return unshareListsOf(db, uid, householdId)
+        } catch (denied: FirebaseFirestoreException) {
+            if (denied.code != PERMISSION_DENIED) throw denied
+        }
+    }
+    unshareListsOf(db, uid, householdId)
+}
+
+/**
+ * M2-147: [unshareListsInTries] after the Leave batch. Until it landed the leaver [uid] was a member of [householdId],
+ * so their other phone could share a list after the first unshare; now the rules deny it. Best effort: nothing resumes
+ * it, so a list left shared stays so until its creator stops sharing it. As the batch, a page sent while the connection
+ * drops is waited for.
  */
 internal suspend fun unshareLateShares(
     db: FirebaseFirestore,
     uid: String,
     householdId: String,
-) = writeTries(Unit) {
+) {
     try {
-        unshareListsOf(db, uid, householdId)
+        unshareListsInTries(db, uid, householdId)
     } catch (expected: FirebaseFirestoreException) {
-        if (expected.code == PERMISSION_DENIED) null else Unit
+        // still left: the caller's Leave stands
     }
 }
--- a/core/data/src/main/kotlin/dk/bjarkebjarke/tally/data/household/FirestoreHouseholdStart.kt
+++ b/core/data/src/main/kotlin/dk/bjarkebjarke/tally/data/household/FirestoreHouseholdStart.kt
@@ -8,7 +8,7 @@
 import com.google.firebase.firestore.Source
 import com.google.firebase.firestore.Transaction
 import com.google.firebase.firestore.TransactionOptions
-import dk.bjarkebjarke.tally.data.list.unshareListsOf
+import dk.bjarkebjarke.tally.data.list.unshareListsInTries
 import dk.bjarkebjarke.tally.data.session.FirestoreSession
 import dk.bjarkebjarke.tally.data.shape.UserPayloads
 import dk.bjarkebjarke.tally.data.shape.toFirestore
@@ -115,11 +115,11 @@
         householdId: String,
     ): Boolean = writesAs(uid) { db -> cleanUpTombstone(db, householdId) }
 
-    /** The caller's own lists shared with [householdId], unshared in pages ([unshareListsOf]). */
+    /** The caller's own lists shared with [householdId], unshared in pages ([unshareListsInTries]). */
     override suspend fun unshareOwnLists(
         uid: String,
         householdId: String,
-    ): Boolean = writesAs(uid) { db -> unshareListsOf(db, uid, householdId) }
+    ): Boolean = writesAs(uid) { db -> unshareListsInTries(db, uid, householdId) }
 
     /** [writes] for the signed-in [uid] only; false when one failed. */
     private suspend fun writesAs(
--- a/core/data/src/main/kotlin/dk/bjarkebjarke/tally/data/household/FirestoreDeleteHousehold.kt
+++ b/core/data/src/main/kotlin/dk/bjarkebjarke/tally/data/household/FirestoreDeleteHousehold.kt
@@ -5,7 +5,7 @@
 import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
 import com.google.firebase.firestore.Query
 import com.google.firebase.firestore.Source
-import dk.bjarkebjarke.tally.data.list.unshareListsOf
+import dk.bjarkebjarke.tally.data.list.unshareListsInTries
 import dk.bjarkebjarke.tally.data.session.FirestoreSession
 import dk.bjarkebjarke.tally.data.shape.HouseholdPayloads
 import dk.bjarkebjarke.tally.data.shape.UserPayloads
@@ -64,7 +64,7 @@
         }
 
     /**
-     * The cleanup, then the unshare of the owner's own lists ([unshareListsOf], PLAN 3.1 Delete household), then the
+     * The cleanup, then the unshare of the owner's own lists ([unshareListsInTries], PLAN 3.1 Delete household), then the
      * owner's clear, which the rules allow once their own member doc is gone (M1-08); false when one failed.
      */
     private suspend fun cleanedUpAndCleared(
@@ -74,7 +74,7 @@
         try {
             val db = session.firestore()
             cleanUpTombstone(db, householdId)
-            unshareListsOf(db, uid, householdId)
+            unshareListsInTries(db, uid, householdId)
             started { db.document("users/$uid").update(UserPayloads.userHousehold(null).toFirestore()) }.await()
             true
         } catch (expected: FirebaseFirestoreException) {
```
