package dk.bjarkebjarke.tally.domain.list

import dk.bjarkebjarke.tally.domain.ListValidation
import dk.bjarkebjarke.tally.domain.NameError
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
    fun check(
        kind: ListKind,
        name: String,
        releaseYearText: String,
        reReleaseYearText: String,
        currentYear: Int,
    ): ItemDraftCheck {
        val nameError = ListValidation.itemName(name)
        val release = if (kind == ListKind.PLAIN) null else yearOf(releaseYearText, currentYear)
        val reRelease = if (kind == ListKind.PLAIN) null else yearOf(reReleaseYearText, currentYear)
        return if (nameError != null) {
            ItemDraftCheck.Invalid(ItemDraftErrors(nameError, null, null))
        } else {
            ItemDraftCheck.Valid(ItemFields(ListValidation.normalizedItemName(name), release, reRelease))
        }
    }

    // Not checked yet: any text is read as no year.
    private fun yearOf(
        text: String,
        currentYear: Int,
    ): Int? = if (text.isBlank() || currentYear < 0) null else null
}
