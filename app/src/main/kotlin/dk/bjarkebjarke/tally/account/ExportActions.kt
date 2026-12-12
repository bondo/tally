package dk.bjarkebjarke.tally.account

import dk.bjarkebjarke.tally.domain.export.ExportFormat

/** What the Export row's controls do (M2.md L17). */
data class ExportActions(
    val onStart: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onChoose: (ExportFormat) -> Unit = {},
    val onMessageShown: () -> Unit = {},
)
