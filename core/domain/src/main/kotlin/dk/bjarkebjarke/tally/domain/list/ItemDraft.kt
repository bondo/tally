package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.NameError
import dk.bjarkebjarke.tally.domain.Validation
import dk.bjarkebjarke.tally.domain.YearError

/** What is wrong with the item sheet's draft, per field, so every wrong field can show its own error at once. */
data class ItemDraftErrors(
    val name: NameError?,
    val releaseYear: YearError?,
    val reReleaseYear: YearError?,
)

/** The result of [ItemDraft.check]: the fields to send, or the errors to show. */
sealed interface ItemDraftCheck {
    data class Valid(
        val fields: ItemFields,
    ) : ItemDraftCheck

    data class Invalid(
        val errors: ItemDraftErrors,
    ) : ItemDraftCheck
}

/** The add and edit sheets' check of the typed text (ITEM-01, ITEM-02). */
object ItemDraft {
    /**
     * [name] and the two year texts as typed, for a list of [kind]. Each field is checked on its own, so all wrong
     * fields show their error at once. A blank year text is no year (ITEM-01.6, ITEM-02.3); any other must be ASCII
     * digits in [ListValidation.year]'s range (OQ-6). No rule relates the two years (OQ-19). A plain list has no year
     * fields: their text is ignored and the fields carry none (ITEM-01.2). What [Valid] holds passes
     * [ListValidation.itemName] and [ListValidation.years], what `Items.add` and `save` check.
     */
    fun check(
        kind: ListKind,
        name: String,
        releaseYearText: String,
        reReleaseYearText: String,
        currentYear: Int,
    ): ItemDraftCheck {
        val hasYears = kind == ListKind.COLLECTION
        val release = if (hasYears) parseYear(releaseYearText, currentYear) else YearRead.None
        val reRelease = if (hasYears) parseYear(reReleaseYearText, currentYear) else YearRead.None
        val errors =
            ItemDraftErrors(
                name = ListValidation.itemName(name),
                releaseYear = (release as? YearRead.Wrong)?.error,
                reReleaseYear = (reRelease as? YearRead.Wrong)?.error,
            )
        return if (errors.name == null && errors.releaseYear == null && errors.reReleaseYear == null) {
            ItemDraftCheck.Valid(
                ItemFields(ListValidation.normalizedItemName(name), release.yearOrNull(), reRelease.yearOrNull()),
            )
        } else {
            ItemDraftCheck.Invalid(errors)
        }
    }

    private sealed interface YearRead {
        data object None : YearRead

        data class Set(
            val year: Int,
        ) : YearRead

        data class Wrong(
            val error: YearError,
        ) : YearRead
    }

    private fun YearRead.yearOrNull(): Int? = (this as? YearRead.Set)?.year

    private fun parseYear(
        text: String,
        currentYear: Int,
    ): YearRead {
        val trimmed = Validation.normalizedName(text)
        if (trimmed.isEmpty()) return YearRead.None
        val year = if (trimmed.all { it in '0'..'9' }) trimmed.toIntOrNull() else null
        val error = if (year == null) YearError.OutOfRange else ListValidation.year(year, currentYear)
        return if (error != null || year == null) YearRead.Wrong(YearError.OutOfRange) else YearRead.Set(year)
    }
}
