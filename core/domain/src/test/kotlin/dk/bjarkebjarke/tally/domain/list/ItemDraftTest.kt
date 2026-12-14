package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.YearError
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll

private const val CURRENT = 2026
private val digits = Arb.string(1..12, Arb.element(('0'..'9').map { Codepoint(it.code) }))

private fun check(
    kind: ListKind = ListKind.COLLECTION,
    name: String = "Alien",
    release: String = "",
    reRelease: String = "",
) = ItemDraft.check(kind, name, release, reRelease, CURRENT)

private fun invalid(result: ItemDraftCheck) = result.shouldBeInstanceOf<ItemDraftCheck.Invalid>().errors

class ItemDraftTest :
    FunSpec({
        test("blank year text is no year, also on both fields") {
            checkAll(Arb.element("", " ", "  \t", "　")) { blank ->
                check(release = blank, reRelease = blank) shouldBe
                    ItemDraftCheck.Valid(ItemFields("Alien", null, null))
            }
        }

        test("every digit string is accepted exactly when its value is in range") {
            checkAll(digits) { text ->
                val value = text.toLongOrNull()
                val inRange = value != null && value in ListValidation.MIN_YEAR..ListValidation.maxYear(CURRENT)
                val result = check(release = text)
                if (inRange) {
                    result shouldBe ItemDraftCheck.Valid(ItemFields("Alien", value.toInt(), null))
                } else {
                    invalid(result).releaseYear shouldBe YearError.OutOfRange
                }
            }
            checkAll(Arb.int(0..3000)) { y ->
                val ok = y in 1900..CURRENT + 50
                (check(release = y.toString()) is ItemDraftCheck.Valid) shouldBe ok
                (check(reRelease = y.toString()) is ItemDraftCheck.Valid) shouldBe ok
            }
        }

        test("boundaries: 1899 and the largest year plus one fail, 1900 and the largest pass") {
            check(release = "1899").shouldBeInstanceOf<ItemDraftCheck.Invalid>()
            check(release = "1900").shouldBeInstanceOf<ItemDraftCheck.Valid>()
            check(release = "2076").shouldBeInstanceOf<ItemDraftCheck.Valid>()
            check(release = "2077").shouldBeInstanceOf<ItemDraftCheck.Invalid>()
            ListValidation.maxYear(CURRENT) shouldBe 2076
        }

        test("anything but ASCII digits is out of range: letters, signs, spaces inside, other scripts, too large") {
            listOf("abc", "+2000", "-2000", "20 00", "2000a", "1e3", "٢٠٠٠", "２０００", "2000.0", "99999999999999999999")
                .forEach { bad -> invalid(check(release = bad)).releaseYear shouldBe YearError.OutOfRange }
        }

        test("year text is trimmed before it is read") {
            check(release = " 2000 ") shouldBe ItemDraftCheck.Valid(ItemFields("Alien", 2000, null))
        }

        test("the two years are checked on their own: both errors at once, either alone, any order") {
            val both = invalid(check(release = "x", reRelease = "y"))
            both.releaseYear shouldBe YearError.OutOfRange
            both.reReleaseYear shouldBe YearError.OutOfRange
            val first = invalid(check(release = "x", reRelease = "2000"))
            first.releaseYear shouldBe YearError.OutOfRange
            first.reReleaseYear shouldBe null
            val second = invalid(check(release = "2000", reRelease = "x"))
            second.releaseYear shouldBe null
            second.reReleaseYear shouldBe YearError.OutOfRange
            check(release = "2000", reRelease = "") shouldBe ItemDraftCheck.Valid(ItemFields("Alien", 2000, null))
            check(release = "", reRelease = "2000") shouldBe ItemDraftCheck.Valid(ItemFields("Alien", null, 2000))
        }

        test("property: each year's error is that of its own text alone, whatever the other holds") {
            val texts =
                Arb.element(
                    "",
                    " ",
                    "x",
                    "1899",
                    "1900",
                    "2000",
                    "2076",
                    "2077",
                    "99999999999",
                    "+2000",
                    " 2001 ",
                )
            checkAll(texts, texts) { r, rr ->
                val both = ItemDraft.check(ListKind.COLLECTION, "Alien", r, rr, CURRENT)
                val onlyRelease = ItemDraft.check(ListKind.COLLECTION, "Alien", r, "", CURRENT)
                val onlyReRelease = ItemDraft.check(ListKind.COLLECTION, "Alien", "", rr, CURRENT)

                fun errorsOf(c: ItemDraftCheck) = (c as? ItemDraftCheck.Invalid)?.errors
                errorsOf(both)?.releaseYear shouldBe errorsOf(onlyRelease)?.releaseYear
                errorsOf(both)?.reReleaseYear shouldBe errorsOf(onlyReRelease)?.reReleaseYear
                if (both is ItemDraftCheck.Valid) {
                    both.fields.releaseYear shouldBe (onlyRelease as ItemDraftCheck.Valid).fields.releaseYear
                    both.fields.reReleaseYear shouldBe (onlyReRelease as ItemDraftCheck.Valid).fields.reReleaseYear
                }
            }
        }

        test("a re-release before the release is allowed (OQ-19)") {
            check(release = "2010", reRelease = "1990") shouldBe ItemDraftCheck.Valid(ItemFields("Alien", 2010, 1990))
        }

        test("the name error shows with the year errors, and a name error alone blocks") {
            val all = invalid(check(name = "  ", release = "x", reRelease = "y"))
            all.name shouldBe NameError.Empty
            all.releaseYear shouldBe YearError.OutOfRange
            invalid(check(name = "")).name shouldBe NameError.Empty
            invalid(check(name = "a".repeat(201))).name shouldBe NameError.TooLong
            invalid(check(name = "a".repeat(201))).releaseYear shouldBe null
        }

        test("the name is saved as ListValidation.normalizedItemName gives it") {
            check(name = "  Alien  ") shouldBe ItemDraftCheck.Valid(ItemFields("Alien", null, null))
        }

        test("a plain list ignores the year text and carries no years, even when it is garbage") {
            check(ListKind.PLAIN, "Milk", "x", "1") shouldBe ItemDraftCheck.Valid(ItemFields("Milk", null, null))
            check(ListKind.PLAIN, "Milk", "2000", "2001") shouldBe ItemDraftCheck.Valid(ItemFields("Milk", null, null))
            val errors = invalid(check(ListKind.PLAIN, "", "x", "y"))
            errors.name shouldBe NameError.Empty
            errors.releaseYear shouldBe null
            errors.reReleaseYear shouldBe null
        }

        test("a draft the check accepts is accepted by ListValidation, what Items.add and save check") {
            val names = Arb.string(0..210)
            val years = Arb.element("", "x", "1899", "1900", "2000", "2076", "2077", "99999999999", " 2001 ")
            checkAll(names, years, years, Arb.element(ListKind.PLAIN, ListKind.COLLECTION)) { n, r, rr, kind ->
                val result = ItemDraft.check(kind, n, r, rr, CURRENT)
                if (result is ItemDraftCheck.Valid) {
                    val f = result.fields
                    ListValidation.itemName(f.name) shouldBe null
                    ListValidation.years(kind, f.releaseYear, f.reReleaseYear, CURRENT) shouldBe null
                }
            }
        }
    })
