package dk.bjarkebjarke.tally.domain.session

import dk.bjarkebjarke.tally.testing.FakeConnectivity
import dk.bjarkebjarke.tally.testing.FakePasswordAuthentication
import dk.bjarkebjarke.tally.testing.NothingToClear
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

private const val EMAIL = "anna@example.com"
private const val PASSWORD = "correct horse battery"
private const val NEW_PASSWORD = "another horse battery"
private val EMAILS = setOf("sendEmailVerification", "sendPasswordReset")
private const val COOLDOWN = PasswordAccount.RESEND_COOLDOWN_MS
private const val WINDOW = PasswordAccount.EMAIL_WINDOW_MS

// BMP and non-BMP code points, never a lone surrogate; padding that Kotlin's trim() removes (M1-13).
private val anyCodePoints = Arb.int(0x20..0x1F64F).filter { it !in 0xD800..0xDFFF }.map { Codepoint(it) }
private val padding = Arb.string(0..4, Arb.element(' ', '\t', '\n', '\u00A0', '\u3000').map { Codepoint(it.code) })
private val addresses = Arb.string(1..40, anyCodePoints).filter { it.isNotBlank() && it == it.trim() }
private val passwords = Arb.bind(padding, Arb.string(12..40, anyCodePoints), padding) { a, core, b -> a + core + b }

/** A fake Firebase that answers [answer] to every call. */
private fun firebase(answer: PasswordAnswer = PasswordAnswer.Done): FakePasswordAuthentication =
    FakePasswordAuthentication(answer, answer, answer, answer, answer).apply {
        reauthenticateAnswer = answer
        updatePasswordAnswer = answer
    }

private fun FakePasswordAuthentication.account(
    online: Boolean = true,
    nowMs: () -> Long = { 0L },
) = PasswordAccount(FakeConnectivity(online), this, NothingToClear, nowMs)

/** Every action the screens start (M1-17), with valid input. */
private val actions: List<suspend PasswordAccount.() -> Enum<*>> =
    listOf(
        { createAccount(EMAIL, PASSWORD) {} },
        { signIn(EMAIL, PASSWORD) },
        { resetPassword(EMAIL) },
        { sendVerificationAgain() },
        { checkVerified() },
        { changePassword(PASSWORD, NEW_PASSWORD) },
    )

/** [action] answers what [table] says to each of Firebase's answers, and [otherwise] to the rest. */
private suspend fun <R> answers(
    action: suspend PasswordAccount.() -> R,
    otherwise: R,
    vararg table: Pair<PasswordAnswer, R>,
) = PasswordAnswer.entries.forEach { answer ->
    withClue(answer) { firebase(answer).account().action() shouldBe (table.toMap()[answer] ?: otherwise) }
}

// trace: M1-15 AUTH-05.3 AUTH-05.4 AUTH-05.6 AUTH-05.7 AUTH-06.5 AUTH-07.2 AUTH-07.4 AUTH-08.1 AUTH-10.1
// trace: M1-15 AUTH-10.2 AUTH-11.1 AUTH-11.2
// trace: M2-49.3.3 AUTH-04.4 AUTH-09.3
// trace: M2-368 AUTH-05.6 AUTH-05.8 AUTH-06.8 AUTH-10.1
// trace: M2-373.1 AUTH-06.9 AUTH-10.1

/** M1-15 (AUTH-05..08, AUTH-10) with a fake Firebase: no answer tells whether an email has an account. */
class PasswordAccountTest :
    FunSpec({
        test("AUTH-10, R3-01: with a refused sign-in, only a new account saves the name (R1-02) and gets an email") {
            PasswordAnswer.entries.forEach { sent ->
                val firebase = FakePasswordAuthentication(verificationAnswer = sent)
                firebase.account().createAccount(EMAIL, PASSWORD) { firebase.steps += "saveName" } shouldBe
                    SignUpResult.CheckYourEmail
                firebase.steps shouldBe listOf("createUser", "saveName", "useAppLanguage", "sendEmailVerification")
            }
            PasswordAnswer.entries.filter { it != PasswordAnswer.Done }.forEach { answer ->
                val firebase = firebase(answer)
                firebase.account().createAccount(EMAIL, PASSWORD) { firebase.steps += "saveName" }
                val tried = if (answer == PasswordAnswer.EmailInUse) listOf("signIn") else emptyList()
                withClue(answer) { firebase.steps shouldBe listOf("createUser") + tried }
            }
        }

        test("AUTH-06.9: a new account's email that did not go out is remembered for its address") {
            PasswordAnswer.entries.forEach { sent ->
                val account = FakePasswordAuthentication(verificationAnswer = sent).account()
                account.createAccount(EMAIL, PASSWORD) {}
                val went = sent == PasswordAnswer.Done || sent == PasswordAnswer.NotSignedIn
                withClue(sent) { account.unsentEmail.value shouldBe EMAIL.takeUnless { went } }
            }
        }

        test("AUTH-06.9, AUTH-10: an email that has an account says the same when nothing could be sent") {
            PasswordAnswer.entries.forEach { answer ->
                listOf(true, false).forEach { verified ->
                    val firebase =
                        FakePasswordAuthentication(
                            createUserAnswer = PasswordAnswer.EmailInUse,
                            verificationAnswer = PasswordAnswer.NoConnection,
                        )
                    firebase.signInAnswer = answer
                    firebase.signedInEmailVerified = verified
                    val account = firebase.account()
                    account.createAccount(EMAIL, PASSWORD) {}
                    val unsent =
                        when (answer) {
                            PasswordAnswer.Done -> !verified

                            PasswordAnswer.NoConnection, PasswordAnswer.Failed -> true

                            // Refused and the like answer as a new account whose email went out, a throttled
                            // sign-in too: wrong passwords can cause it, so it must tell nothing.
                            else -> false
                        }
                    withClue("$answer verified=$verified") {
                        account.unsentEmail.value shouldBe EMAIL.takeIf { unsent }
                    }
                }
            }
        }

        test("AUTH-10.1: a later sign-up answered as sent is not left saying that the email could not be sent") {
            listOf(PasswordAnswer.Refused, PasswordAnswer.TooManyAttempts).forEach { answer ->
                val firebase = FakePasswordAuthentication(createUserAnswer = PasswordAnswer.EmailInUse)
                firebase.signInAnswer = PasswordAnswer.NoConnection
                val account = firebase.account()
                account.createAccount(EMAIL, PASSWORD) {}
                firebase.signInAnswer = answer
                account.createAccount(EMAIL, PASSWORD) {}
                withClue(answer) { account.unsentEmail.value shouldBe null }
            }
        }

        test("AUTH-06.9: only Send again that worked ends it, whatever it answered before") {
            PasswordAnswer.entries.forEach { again ->
                var now = 0L
                val firebase = FakePasswordAuthentication(verificationAnswer = PasswordAnswer.Failed)
                val account = firebase.account { now }
                account.createAccount(EMAIL, PASSWORD) {}
                now += COOLDOWN
                firebase.verificationAnswer = again
                val result = account.sendVerificationAgain()
                withClue(again) {
                    account.unsentEmail.value shouldBe EMAIL.takeUnless { result == VerificationResult.Sent }
                }
            }
        }

        test("AUTH-06.9: offline or too soon, Send again ends nothing") {
            val connectivity = FakeConnectivity()
            val firebase = FakePasswordAuthentication(verificationAnswer = PasswordAnswer.TooManyAttempts)
            val account = PasswordAccount(connectivity, firebase, NothingToClear) { 0L }
            account.createAccount(EMAIL, PASSWORD) {}
            account.sendVerificationAgain() shouldBe VerificationResult.TryAgainLater
            connectivity.online = false
            account.sendVerificationAgain() shouldBe VerificationResult.NeedsConnection
            account.unsentEmail.value shouldBe EMAIL
        }

        test("AUTH-06.9: a failed Send again after a link went out says nothing new") {
            var now = 0L
            val firebase = firebase()
            val account = firebase.account { now }
            account.createAccount(EMAIL, PASSWORD) {}
            now += COOLDOWN
            firebase.verificationAnswer = PasswordAnswer.Failed
            account.sendVerificationAgain() shouldBe VerificationResult.Failed
            account.unsentEmail.value shouldBe null
        }

        test("AUTH-06.9: a later sign-up's email to the same address ends it, one to another does not") {
            val firebase = FakePasswordAuthentication(verificationAnswer = PasswordAnswer.Failed)
            val account = firebase.account()
            account.createAccount(EMAIL, PASSWORD) {}
            firebase.verificationAnswer = PasswordAnswer.Done
            account.createAccount("ben@example.com", PASSWORD) {}
            account.unsentEmail.value shouldBe EMAIL
            account.createAccount(EMAIL, PASSWORD) {}
            account.unsentEmail.value shouldBe null
        }

        test("AUTH-06.9: the address is kept as the screen names it, trimmed and in lower case") {
            checkAll(padding, Arb.element("Anna@Example.COM", "BEN@example.com", "cy@example.com"), padding) {
                before,
                address,
                after,
                ->
                val account = FakePasswordAuthentication(verificationAnswer = PasswordAnswer.Failed).account()
                account.createAccount(before + address + after, PASSWORD) {}
                account.unsentEmail.value shouldBe address.lowercase()
            }
        }

        test("AUTH-05.8: the password of the account the email has signs in; anything else answers as before") {
            data class Row(
                val signIn: PasswordAnswer,
                val verified: Boolean,
                val result: SignUpResult,
                val steps: List<String>,
                val counted: Boolean,
            )
            val tried = listOf("createUser", "signIn")
            val named = tried + "saveName true"
            val sent = tried + listOf("saveName true", "useAppLanguage", "sendEmailVerification")
            val rows =
                PasswordAnswer.entries.flatMap { answer ->
                    listOf(true, false).map { verified ->
                        when (answer) {
                            PasswordAnswer.Done -> {
                                if (verified) {
                                    Row(answer, true, SignUpResult.SignedIn, named, counted = false)
                                } else {
                                    Row(answer, false, SignUpResult.CheckYourEmail, sent, counted = true)
                                }
                            }

                            PasswordAnswer.SecondFactorRequired -> {
                                Row(answer, verified, SignUpResult.SecondFactorNeeded, tried, counted = false)
                            }

                            // No answer: not counted, so a cut connection tells nothing (AUTH-10).
                            PasswordAnswer.NoConnection, PasswordAnswer.Failed -> {
                                Row(answer, verified, SignUpResult.CheckYourEmail, tried, counted = false)
                            }

                            else -> {
                                Row(answer, verified, SignUpResult.CheckYourEmail, tried, counted = true)
                            }
                        }
                    }
                }
            rows.forEach { row ->
                val firebase = FakePasswordAuthentication(createUserAnswer = PasswordAnswer.EmailInUse)
                firebase.signInAnswer = row.signIn
                firebase.signedInEmailVerified = row.verified
                val account = firebase.account()
                withClue(row) {
                    account.createAccount(EMAIL, PASSWORD) { firebase.steps += "saveName $it" } shouldBe row.result
                    firebase.steps shouldBe row.steps
                    firebase.emails shouldBe listOf(EMAIL, EMAIL)
                    firebase.passwords shouldBe listOf(PASSWORD, PASSWORD)
                    account.sendVerificationAgain() shouldBe
                        if (row.counted) VerificationResult.TryAgainLater else VerificationResult.Sent
                }
            }
        }

        test("AUTH-06.8: an email that could not be sent for lack of a connection or a failure is not counted") {
            listOf(PasswordAnswer.Done, PasswordAnswer.EmailInUse).forEach { created ->
                PasswordAnswer.entries.forEach { sent ->
                    val firebase = FakePasswordAuthentication(createUserAnswer = created, verificationAnswer = sent)
                    var now = 0L // moves at each reading, so only the counted time gives its slot back
                    val account = firebase.account { ++now }
                    account.createAccount(EMAIL, PASSWORD) {} shouldBe SignUpResult.CheckYourEmail
                    firebase.verificationAnswer = PasswordAnswer.Done
                    val counted =
                        sent in
                            setOf(PasswordAnswer.Done, PasswordAnswer.NotSignedIn, PasswordAnswer.TooManyAttempts)
                    withClue("$created, $sent") {
                        account.sendVerificationAgain() shouldBe
                            if (counted) VerificationResult.TryAgainLater else VerificationResult.Sent
                    }
                }
            }
        }

        test("AUTH-05.8: the sign-up's email is sent whatever the limits say, and counts for them") {
            var now = 0L
            val firebase = FakePasswordAuthentication(createUserAnswer = PasswordAnswer.EmailInUse)
            val account = firebase.account { now }
            repeat(PasswordAccount.MAX_EMAILS_PER_WINDOW + 1) {
                account.createAccount(EMAIL, PASSWORD) {} shouldBe SignUpResult.CheckYourEmail
            }
            firebase.steps.count { it == "sendEmailVerification" } shouldBe PasswordAccount.MAX_EMAILS_PER_WINDOW + 1
            now = COOLDOWN
            account.sendVerificationAgain() shouldBe VerificationResult.TryAgainLater
        }

        test("AUTH-06.8: the sign-up's email counts before the name is saved, so Send again cannot slip in") {
            listOf(PasswordAnswer.Done, PasswordAnswer.EmailInUse).forEach { created ->
                val account = FakePasswordAuthentication(createUserAnswer = created).account()
                account.createAccount(EMAIL, PASSWORD) {
                    account.sendVerificationAgain() shouldBe VerificationResult.TryAgainLater
                }
            }
        }

        test("create account: Firebase's other answers") {
            answers(
                { createAccount(EMAIL, PASSWORD) {} },
                SignUpResult.Failed,
                PasswordAnswer.Done to SignUpResult.CheckYourEmail,
                PasswordAnswer.EmailInUse to SignUpResult.CheckYourEmail,
                PasswordAnswer.InvalidEmail to SignUpResult.InvalidEmail,
                PasswordAnswer.WeakPassword to SignUpResult.PasswordTooShort,
                PasswordAnswer.TooManyAttempts to SignUpResult.TooManyAttempts,
                PasswordAnswer.NoConnection to SignUpResult.NeedsConnection,
            )
        }

        test("#405: while a copy a failed clear left cannot be deleted, sign-up and sign-in fail, Firebase unasked") {
            val firebase = firebase()
            val stuck = PasswordAccount(FakeConnectivity(), firebase, { false }) { 0L }
            stuck.createAccount(EMAIL, PASSWORD) {} shouldBe SignUpResult.Failed
            stuck.signIn(EMAIL, PASSWORD) shouldBe PasswordSignInResult.Failed
            firebase.steps shouldBe emptyList()
            val offline = PasswordAccount(FakeConnectivity(online = false), firebase, { false }) { 0L }
            offline.signIn(EMAIL, PASSWORD) shouldBe PasswordSignInResult.NeedsConnection // the clear needs none
        }

        test("OQ-34(c), AUTH-10: every refused sign-in is one message") {
            answers(
                { signIn(EMAIL, PASSWORD) },
                PasswordSignInResult.WrongEmailOrPassword,
                PasswordAnswer.Done to PasswordSignInResult.SignedIn,
                PasswordAnswer.SecondFactorRequired to PasswordSignInResult.SecondFactorNeeded,
                PasswordAnswer.TooManyAttempts to PasswordSignInResult.TooManyAttempts,
                PasswordAnswer.NoConnection to PasswordSignInResult.NeedsConnection,
            )
            // #599: a disabled or deleted account still reads as a wrong email or password at sign-in (AUTH-10).
            FakePasswordAuthentication()
                .apply { signInAnswer = PasswordAnswer.AccountUnavailable }
                .account()
                .signIn(EMAIL, PASSWORD) shouldBe PasswordSignInResult.WrongEmailOrPassword
        }

        test("AUTH-08, AUTH-10: a reset answers the same whether or not the email has an account") {
            answers(
                { resetPassword(EMAIL) },
                PasswordResetResult.Failed,
                PasswordAnswer.Done to PasswordResetResult.SentIfAccountExists,
                PasswordAnswer.Refused to PasswordResetResult.SentIfAccountExists,
                PasswordAnswer.AccountUnavailable to PasswordResetResult.SentIfAccountExists,
                PasswordAnswer.InvalidEmail to PasswordResetResult.InvalidEmail,
                PasswordAnswer.TooManyAttempts to PasswordResetResult.TooManyAttempts,
                PasswordAnswer.NoConnection to PasswordResetResult.NeedsConnection,
            )
        }

        test("AUTH-06, AUTH-10: Send again and Continue answer with nobody signed in as for an unverified user") {
            answers(
                { sendVerificationAgain() },
                VerificationResult.Failed,
                PasswordAnswer.Done to VerificationResult.Sent,
                PasswordAnswer.NotSignedIn to VerificationResult.Sent,
                PasswordAnswer.TooManyAttempts to VerificationResult.TryAgainLater,
                PasswordAnswer.NoConnection to VerificationResult.NeedsConnection,
            )
            answers(
                { checkVerified() },
                VerificationResult.Failed,
                PasswordAnswer.Done to VerificationResult.Verified,
                PasswordAnswer.NotVerified to VerificationResult.NotVerifiedYet,
                PasswordAnswer.NotSignedIn to VerificationResult.NotVerifiedYet,
                PasswordAnswer.TooManyAttempts to VerificationResult.TryAgainLater,
                PasswordAnswer.NoConnection to VerificationResult.NeedsConnection,
            )
        }

        test("a blank email, an empty password or a new one under 12 code points never reaches Firebase") {
            checkAll(padding, Arb.string(0..11, anyCodePoints)) { blank, short ->
                val firebase = firebase()
                val account = firebase.account()
                account.createAccount(blank, PASSWORD) {} shouldBe SignUpResult.InvalidEmail
                account.createAccount(EMAIL, short) {} shouldBe SignUpResult.PasswordTooShort
                account.signIn(blank, PASSWORD) shouldBe PasswordSignInResult.WrongEmailOrPassword
                account.signIn(EMAIL, "") shouldBe PasswordSignInResult.WrongEmailOrPassword
                account.resetPassword(blank) shouldBe PasswordResetResult.InvalidEmail
                account.changePassword("", NEW_PASSWORD) shouldBe ChangePasswordResult.WrongPassword
                account.changePassword("", short) shouldBe ChangePasswordResult.WrongPassword
                account.changePassword(PASSWORD, short) shouldBe ChangePasswordResult.PasswordTooShort
                firebase.steps.shouldBeEmpty()
            }
        }

        test("the email reaches Firebase trimmed, the password exactly as typed") {
            checkAll(padding, addresses, padding, passwords) { before, address, after, password ->
                val firebase = firebase()
                val account = firebase.account()
                account.createAccount(before + address + after, password) {} shouldBe SignUpResult.CheckYourEmail
                account.signIn(before + address + after, password) shouldBe PasswordSignInResult.SignedIn
                account.resetPassword(before + address + after) shouldBe PasswordResetResult.SentIfAccountExists
                firebase.emails shouldBe listOf(address, address, address)
                firebase.passwords shouldBe listOf(password, password)
            }
        }

        test("OQ-29: every email goes out in the app's language, set right before it") {
            PasswordAnswer.entries.forEach { answer ->
                actions.forEach { action ->
                    val firebase = firebase(answer)
                    firebase.account().action()
                    val steps = firebase.steps
                    withClue("$answer: $steps") {
                        val emails = steps.indices.filter { steps[it] in EMAILS }
                        emails.forEach { steps.getOrNull(it - 1) shouldBe "useAppLanguage" }
                        steps.count { it == "useAppLanguage" } shouldBe emails.size
                    }
                }
            }
        }

        test("offline: every action needs a connection, after any field error, and asks Firebase nothing (SYNC-03)") {
            actions.forEach { action ->
                val firebase = firebase()
                firebase.account(online = false).action().name shouldBe "NeedsConnection"
                firebase.steps.shouldBeEmpty()
            }
            val firebase = firebase()
            val offline = firebase.account(online = false)
            offline.createAccount(" ", PASSWORD) {} shouldBe SignUpResult.InvalidEmail
            offline.createAccount(EMAIL, "short") {} shouldBe SignUpResult.PasswordTooShort
            offline.signIn(" ", PASSWORD) shouldBe PasswordSignInResult.WrongEmailOrPassword
            offline.resetPassword(" ") shouldBe PasswordResetResult.InvalidEmail
            offline.changePassword("", NEW_PASSWORD) shouldBe ChangePasswordResult.WrongPassword
            offline.changePassword(PASSWORD, "short") shouldBe ChangePasswordResult.PasswordTooShort
            firebase.steps.shouldBeEmpty()
        }

        test("AUTH-11: change password signs in again first, then sets the new password, both exactly as typed") {
            checkAll(passwords, passwords) { current, new ->
                val firebase = firebase()
                firebase.account().changePassword(current, new) shouldBe ChangePasswordResult.Changed
                firebase.steps shouldBe listOf("reauthenticate", "updatePassword")
                firebase.passwords shouldBe listOf(current, new)
                firebase.emails.shouldBeEmpty()
            }
        }

        test("AUTH-04.4, AUTH-09.3: after the code the new password is set without asking for the current one again") {
            checkAll(passwords) { new ->
                val firebase = firebase()
                firebase.account().changePasswordAfterCode(new) shouldBe ChangePasswordResult.Changed
                firebase.steps shouldBe listOf("updatePassword")
                firebase.passwords shouldBe listOf(new)
            }
        }

        test(
            "AUTH-11, AUTH-09.3: after the code a short new password, offline and Firebase's answers as for the change",
        ) {
            val firebase = firebase()
            firebase.account().changePasswordAfterCode("short") shouldBe ChangePasswordResult.PasswordTooShort
            firebase.account(online = false).changePasswordAfterCode(NEW_PASSWORD) shouldBe
                ChangePasswordResult.NeedsConnection
            firebase.steps.shouldBeEmpty()
            PasswordAnswer.entries.forEach { answer ->
                val failing = FakePasswordAuthentication().apply { updatePasswordAnswer = answer }
                withClue(answer) {
                    failing.account().changePasswordAfterCode(NEW_PASSWORD) shouldBe
                        when (answer) {
                            PasswordAnswer.Done -> ChangePasswordResult.Changed
                            PasswordAnswer.WeakPassword -> ChangePasswordResult.PasswordTooShort
                            PasswordAnswer.TooManyAttempts -> ChangePasswordResult.TooManyAttempts
                            PasswordAnswer.NoConnection -> ChangePasswordResult.NeedsConnection
                            else -> ChangePasswordResult.Failed
                        }
                }
            }
        }

        test("AUTH-11, M1.md: a failed sign-in again changes nothing; a wrong password is one answer") {
            PasswordAnswer.entries.filter { it != PasswordAnswer.Done }.forEach { answer ->
                val firebase = FakePasswordAuthentication().apply { reauthenticateAnswer = answer }
                val result = firebase.account().changePassword(PASSWORD, NEW_PASSWORD)
                withClue(answer) {
                    result shouldBe
                        when (answer) {
                            PasswordAnswer.Refused -> ChangePasswordResult.WrongPassword

                            // #599: not "wrong"
                            PasswordAnswer.AccountUnavailable -> ChangePasswordResult.Failed

                            PasswordAnswer.TooManyAttempts -> ChangePasswordResult.TooManyAttempts

                            PasswordAnswer.NoConnection -> ChangePasswordResult.NeedsConnection

                            PasswordAnswer.SecondFactorRequired -> ChangePasswordResult.SecondFactorNeeded

                            else -> ChangePasswordResult.Failed
                        }
                    firebase.steps shouldBe listOf("reauthenticate")
                }
            }
        }

        test("AUTH-11: the new password's answers once signed in again") {
            PasswordAnswer.entries.forEach { answer ->
                val firebase = FakePasswordAuthentication().apply { updatePasswordAnswer = answer }
                withClue(answer) {
                    firebase.account().changePassword(PASSWORD, NEW_PASSWORD) shouldBe
                        when (answer) {
                            PasswordAnswer.Done -> ChangePasswordResult.Changed
                            PasswordAnswer.WeakPassword -> ChangePasswordResult.PasswordTooShort
                            PasswordAnswer.TooManyAttempts -> ChangePasswordResult.TooManyAttempts
                            PasswordAnswer.NoConnection -> ChangePasswordResult.NeedsConnection
                            else -> ChangePasswordResult.Failed
                        }
                }
            }
        }

        test("R1-01: Send again spaces the emails and answers the same whether or not the email had an account") {
            checkAll(Arb.list(Arb.long(0L..2 * COOLDOWN), 1..20)) { gaps ->
                // A new account (Firebase sends) and an email that had one (nobody signed in: Firebase sends nothing).
                val runs =
                    listOf(
                        PasswordAnswer.Done to PasswordAnswer.Done,
                        PasswordAnswer.EmailInUse to PasswordAnswer.NotSignedIn,
                    ).map { (created, sent) ->
                        var now = 0L
                        val firebase = FakePasswordAuthentication(createUserAnswer = created, verificationAnswer = sent)
                        firebase.signInAnswer = PasswordAnswer.Refused
                        val account = firebase.account { now }
                        account.createAccount(EMAIL, PASSWORD) {}
                        val asked = mutableListOf(0L) // the sign-up's email counts, sent or not
                        val results =
                            gaps.map { gap ->
                                now += gap
                                val before = firebase.steps.size
                                account.sendVerificationAgain().also { if (firebase.steps.size > before) asked += now }
                            }
                        results to asked
                    }
                runs[0] shouldBe runs[1]
                val asked = runs[0].second
                withClue(asked) {
                    asked.zipWithNext { a, b -> b - a >= COOLDOWN }.all { it } shouldBe true
                    val mostInAnHour = asked.maxOf { t -> asked.count { it in t until t + WINDOW } }
                    (mostInAnHour <= PasswordAccount.MAX_EMAILS_PER_WINDOW) shouldBe true
                }
            }
        }

        test("R1-01: Send again is Try again later a minute after an email and after five in an hour, then sent") {
            var now = 0L
            val firebase = FakePasswordAuthentication()
            val account = firebase.account { now }
            account.createAccount(EMAIL, PASSWORD) {} // the sign-up's email counts
            firebase.verificationAnswer = PasswordAnswer.Failed
            now = COOLDOWN - 1
            account.sendVerificationAgain() shouldBe VerificationResult.TryAgainLater
            firebase.steps.count { it == "sendEmailVerification" } shouldBe 1
            now = COOLDOWN // R2-01: a Send again that never went out uses none of the limits
            account.sendVerificationAgain() shouldBe VerificationResult.Failed
            firebase.verificationAnswer = PasswordAnswer.NoConnection
            account.sendVerificationAgain() shouldBe VerificationResult.NeedsConnection
            firebase.verificationAnswer = PasswordAnswer.Done
            repeat(PasswordAccount.MAX_EMAILS_PER_WINDOW - 1) { n ->
                now = COOLDOWN * (n + 1)
                account.sendVerificationAgain() shouldBe VerificationResult.Sent
            }
            now = WINDOW - 1
            account.sendVerificationAgain() shouldBe VerificationResult.TryAgainLater
            now = WINDOW
            account.sendVerificationAgain() shouldBe VerificationResult.Sent
            firebase.steps.count { it == "sendEmailVerification" } shouldBe PasswordAccount.MAX_EMAILS_PER_WINDOW + 3
        }
    })
