package dk.bjarkebjarke.tally.domain.account

import dk.bjarkebjarke.tally.domain.session.GoogleIdToken
import dk.bjarkebjarke.tally.domain.session.PasswordAnswer
import dk.bjarkebjarke.tally.testing.FakeGoogleCredentials
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

private const val PASSWORD = "correct horse battery"

// trace: M1-32 AUTH-04.4
// trace: M2-49.3.3 AUTH-04.4 AUTH-09.3
// trace: M2-134 AUTH-04.4 AUTH-09.3

/** Firebase's Google re-auth answering [answer]; [steps] and [tokens] record the calls. */
private class FakeAccountDeletion(
    val steps: MutableList<String>,
    var answer: DeletionAnswer = DeletionAnswer.Done,
) : AccountDeletion {
    val tokens = mutableListOf<String>()

    override suspend fun reauthenticateWithGoogle(idToken: String): DeletionAnswer {
        steps += "reauthenticateWithGoogle"
        tokens += idToken
        return answer
    }

    override suspend fun hasOtherMembers(
        uid: String,
        householdId: String,
    ) = error("not part of the re-auth")

    override suspend fun anonymiseOwnItems(
        uid: String,
        householdId: String,
    ) = error("not part of the re-auth")

    override suspend fun deleteOwnLists(uid: String) = error("not part of the re-auth")

    override suspend fun deleteUserDoc(uid: String) = error("not part of the re-auth")

    override suspend fun deleteAuthUser() = error("not part of the re-auth")
}

/** One phone's re-auth over fakes that share [steps]. */
private class Phone {
    val steps = mutableListOf<String>()
    val passwords = FakePasswordAuthentication(steps = steps)
    val google = FakeGoogleCredentials(steps = steps)
    val deletion = FakeAccountDeletion(steps)
    val reauthentication = Reauthentication(passwords, google, deletion)
}

/** AUTH-04, M1-32.1: the recent sign-in before the deletion's first write (PLAN 3.1 Account deletion). */
class ReauthenticationTest :
    FunSpec({
        test("the password signs in again with exactly what was typed; Firebase's refusals map to the results") {
            val expected =
                mapOf(
                    PasswordAnswer.Done to null,
                    PasswordAnswer.Refused to DeleteAccountResult.WrongPassword,
                    PasswordAnswer.TooManyAttempts to DeleteAccountResult.TooManyAttempts,
                    PasswordAnswer.NoConnection to DeleteAccountResult.NeedsConnection,
                    PasswordAnswer.SecondFactorRequired to DeleteAccountResult.SecondFactorNeeded,
                )
            PasswordAnswer.entries.forEach { answer ->
                val phone = Phone()
                phone.passwords.reauthenticateAnswer = answer
                withClue(answer) {
                    phone.reauthentication.signIn(RecentSignIn.Password(PASSWORD)) shouldBe
                        expected.getOrDefault(answer, DeleteAccountResult.Failed)
                    phone.steps shouldBe listOf("reauthenticate")
                    phone.passwords.passwords shouldBe listOf(PASSWORD)
                }
            }
        }

        test("any non-empty password goes to Firebase unchanged; an empty one is wrong without asking") {
            checkAll(Arb.string(1..40)) { password ->
                val phone = Phone()
                phone.reauthentication.signIn(RecentSignIn.Password(password)) shouldBe null
                phone.passwords.passwords shouldBe listOf(password)
            }
            val phone = Phone()
            phone.reauthentication.signIn(RecentSignIn.Password("")) shouldBe DeleteAccountResult.WrongPassword
            phone.steps shouldBe emptyList()
        }

        test("Google: the picked account's token signs in again; another account is the wrong account") {
            val expected =
                mapOf(
                    DeletionAnswer.Done to null,
                    DeletionAnswer.Refused to DeleteAccountResult.WrongAccount,
                    DeletionAnswer.TooManyAttempts to DeleteAccountResult.TooManyAttempts,
                    DeletionAnswer.NoConnection to DeleteAccountResult.NeedsConnection,
                    DeletionAnswer.SecondFactorRequired to DeleteAccountResult.SecondFactorNeeded,
                )
            DeletionAnswer.entries.forEach { answer ->
                val phone = Phone()
                phone.deletion.answer = answer
                withClue(answer) {
                    phone.reauthentication.signIn(RecentSignIn.Google) shouldBe
                        expected.getOrDefault(answer, DeleteAccountResult.Failed)
                    phone.steps shouldBe listOf("idToken", "reauthenticateWithGoogle")
                    phone.deletion.tokens shouldBe listOf("fake-google-id-token")
                }
            }
        }

        test("a closed picker is cancelled, no account or a failed picker fails; Firebase is not asked") {
            val expected =
                mapOf(
                    GoogleIdToken.Cancelled to DeleteAccountResult.Cancelled,
                    GoogleIdToken.NoAccount to DeleteAccountResult.Failed,
                    GoogleIdToken.Failed to DeleteAccountResult.Failed,
                )
            expected.forEach { (token, result) ->
                val phone = Phone()
                phone.google.answer = token
                withClue(token) {
                    phone.reauthentication.signIn(RecentSignIn.Google) shouldBe result
                    phone.steps shouldBe listOf("idToken")
                }
            }
        }

        test("the password never shows in a log") {
            RecentSignIn.Password(PASSWORD).toString().contains(PASSWORD) shouldBe false
        }
    })
