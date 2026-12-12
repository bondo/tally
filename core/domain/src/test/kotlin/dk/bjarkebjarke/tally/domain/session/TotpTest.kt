package dk.bjarkebjarke.tally.domain.session

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.net.URI
import java.net.URLDecoder

private const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
private val keys = Arb.string(16..32, Arb.element(BASE32.toList()).map { Codepoint(it.code) })
private val emails =
    Arb
        .string(1..30, Arb.int(0x20..0x1F64F).filter { it !in 0xD800..0xDFFF }.map { Codepoint(it) })
        .filter { it.isNotBlank() }
private val sixDigits = Arb.string(6..6, Arb.element("0123456789".toList()).map { Codepoint(it.code) })

private fun query(uri: String): Map<String, String> =
    URI(uri).rawQuery.split('&').associate {
        val (k, v) = it.split('=', limit = 2)
        k to URLDecoder.decode(v, "UTF-8")
    }

class TotpTest :
    FunSpec({
        test("a code is exactly six ASCII digits") {
            checkAll(sixDigits) { TotpCode.parse(it)?.digits shouldBe it }
            listOf("", "12345", "1234567", "12345a", "١٢٣٤٥٦", "12 34", "-12345", "12.456").forEach {
                TotpCode.parse(it) shouldBe null
            }
        }

        test("a code pasted with spaces around or inside the groups still parses") {
            TotpCode.parse(" 123 456 ")?.digits shouldBe "123456"
            TotpCode.parse("123456\n")?.digits shouldBe "123456"
        }

        test("a secret takes base32 only, in either case, and shows in groups of four") {
            TotpSecret.parse("abcd efgh 2345 67")?.key shouldBe "ABCDEFGH234567"
            TotpSecret.parse("ABCDEFGH234567")?.grouped() shouldBe "ABCD EFGH 2345 67"
            listOf("", "ABC1", "ABC=", "ABC-DEF", "ÆBCD").forEach { TotpSecret.parse(it) shouldBe null }
        }

        test("the otpauth URI carries the secret, issuer, email, SHA1, six digits and thirty seconds") {
            checkAll(keys, emails) { key, email ->
                val uri = TotpSetup(TotpSecret.parse(key)!!, email).otpauthUri()
                uri.startsWith("otpauth://totp/") shouldBe true
                val q = query(uri)
                q["secret"] shouldBe key
                q["issuer"] shouldBe "Tally"
                q["algorithm"] shouldBe "SHA1"
                q["digits"] shouldBe "6"
                q["period"] shouldBe "30"
                URLDecoder.decode(URI(uri).rawPath.removePrefix("/"), "UTF-8") shouldBe "Tally:$email"
                uri.none { it == ' ' || it == '\n' } shouldBe true
            }
        }

        test("an email with reserved characters cannot add or change a query parameter") {
            val uri = TotpSetup(TotpSecret.parse("ABCDEFGH234567")!!, "a&secret=X?b#c@d.dk").otpauthUri()
            query(uri)["secret"] shouldBe "ABCDEFGH234567"
            uri.count { it == '?' } shouldBe 1
            uri.contains('#') shouldBe false
        }

        test("the answers cover the cases the screens tell apart") {
            TotpAnswer.entries.map { it.name }.toSet() shouldBe
                setOf(
                    "Done",
                    "WrongCode",
                    "TooManyAttempts",
                    "NoConnection",
                    "RecentLoginRequired",
                    "NotSignedIn",
                    "EnrollmentRefused",
                    "Failed",
                )
        }
    })
