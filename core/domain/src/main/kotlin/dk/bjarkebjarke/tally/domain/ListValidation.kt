package dk.bjarkebjarke.tally.domain

import dk.bjarkebjarke.tally.domain.list.ListKind

enum class YearError { OutOfRange }

enum class YearsError { ReleaseOutOfRange, ReReleaseOutOfRange, NotOnPlainList }

/** Input rules for list and item fields (M2.md L1, OQ-6, OQ-19); names follow the blank rule of [Validation.name]. */
object ListValidation {
    const val MAX_LIST_NAME_CODE_POINTS = 80
    const val MAX_ITEM_NAME_CODE_POINTS = 200
    const val MIN_YEAR = 1900
    const val YEARS_AHEAD = 50

    /** 1 to 80 code points, same blank rule as [Validation.name] (M2.md L1). */
    fun listName(raw: String): NameError? = Validation.checkName(raw, MAX_LIST_NAME_CODE_POINTS)

    /** 1 to 200 code points, same blank rule as [Validation.name] (M2.md L1). */
    fun itemName(raw: String): NameError? = Validation.checkName(raw, MAX_ITEM_NAME_CODE_POINTS)

    /** The list name to save, what [listName] validated. */
    fun normalizedListName(raw: String): String = Validation.normalizedName(raw)

    /** The item name to save, what [itemName] validated. */
    fun normalizedItemName(raw: String): String = Validation.normalizedName(raw)

    /** The largest year [year] accepts, for the error's format argument (L15). */
    fun maxYear(currentYear: Int): Int = currentYear + YEARS_AHEAD

    /** A year from 1900 to [currentYear] plus 50 (OQ-6); [currentYear] is injected, never read from a clock. */
    fun year(
        year: Int,
        currentYear: Int,
    ): YearError? = if (year in MIN_YEAR..maxYear(currentYear)) null else YearError.OutOfRange

    /**
     * The two optional years of an item (OQ-19): each only has to be in range, either may be set alone and no rule
     * relates them. A plain list takes none.
     */
    fun years(
        kind: ListKind,
        releaseYear: Int?,
        reReleaseYear: Int?,
        currentYear: Int,
    ): YearsError? =
        when {
            kind == ListKind.PLAIN && (releaseYear != null || reReleaseYear != null) -> YearsError.NotOnPlainList
            releaseYear != null && year(releaseYear, currentYear) != null -> YearsError.ReleaseOutOfRange
            reReleaseYear != null && year(reReleaseYear, currentYear) != null -> YearsError.ReReleaseOutOfRange
            else -> null
        }
}
