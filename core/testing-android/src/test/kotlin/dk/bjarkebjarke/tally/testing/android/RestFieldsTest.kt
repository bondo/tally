package dk.bjarkebjarke.tally.testing.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** #1074: the string field of a REST document answer, read without the app's Firestore SDK (JVM, no org.json). */
class RestFieldsTest {
    private val body =
        """
        {
          "name": "projects/demo-tally/databases/(default)/documents/users/u1",
          "fields": {
            "householdId": { "stringValue": "h-1" },
            "name": {
              "stringValue": "Alma \"Bech\" \u00d8"
            },
            "count": { "integerValue": "3" }
          },
          "createTime": "2026-12-18T12:00:00Z"
        }
        """.trimIndent()

    @Test
    fun readsAStringField() = assertEquals("h-1", RestFields.string(body, "householdId"))

    @Test
    fun unescapesQuotesAndUnicode() = assertEquals("Alma \"Bech\" \u00d8", RestFields.string(body, "name"))

    @Test
    fun aMissingFieldIsNull() = assertNull(RestFields.string(body, "displayName"))

    @Test
    fun aFieldOfAnotherTypeIsNull() = assertNull(RestFields.string(body, "count"))

    @Test
    fun anEmptyAnswerIsNull() = assertNull(RestFields.string("", "name"))

    @Test
    fun aFieldNameInsideAValueIsNotTheField() =
        assertNull(RestFields.string("""{"fields":{"a":{"stringValue":"\"b\": {\"stringValue\": \"x\"}"}}}""", "b"))

    @Test
    fun unescapesCarriageReturnBackspaceAndFormFeed() =
        assertEquals(
            "a\rb\bc\u000c",
            RestFields.string("""{"fields":{"a":{"stringValue":"a\rb\bc\f"}}}""", "a"),
        )
}
