package dk.bjarkebjarke.tally.data.shape

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.File

// trace: M2-76
class InlinePayloadTest {
    private val main = File("src/main/kotlin")

    /** The `.set(` and `.update(` calls in [text] whose arguments neither use a payload builder nor toFirestore(). */
    private fun inline(text: String): List<String> =
        Regex("""\.(set|update)\(""")
            .findAll(text)
            .mapNotNull { match ->
                var depth = 1
                var at = match.range.last + 1
                while (depth > 0 && at < text.length) {
                    when (text[at++]) {
                        '(' -> depth++
                        ')' -> depth--
                    }
                }
                val call = text.substring(match.range.first, at)
                val flag = call == ".set(false)" || call == ".set(true)" // an AtomicBoolean
                call.takeUnless { "toFirestore()" in it || "Payloads." in it || flag }
            }.toList()

    @Test
    fun `no write sends a payload built at the call site`() {
        val offenders =
            main
                .walkTopDown()
                .filter { it.extension == "kt" && "/shape/" !in it.path }
                .flatMap { file -> inline(file.readText()).map { "${file.name}: ${it.replace(Regex("\\s+"), " ")}" } }
                .toList()
        offenders.shouldBeEmpty()
    }

    @Test
    fun `the Firestore sentinels are named in the payload builders only`() {
        val users =
            main
                .walkTopDown()
                .filter { it.extension == "kt" && "/shape/" !in it.path && "FieldValue" in it.readText() }
                .map { it.name }
                .toList()
        users.shouldBeEmpty()
    }

    @Test
    fun `the scan finds an inline payload and passes a built one`() {
        inline("batch.set(ref, mapOf(\"a\" to FieldValue.increment(1)))").size shouldBe 1
        inline("doc.update(ref, mapOf(\"a\" to 1)).commit()").size shouldBe 1
        inline("doc.update(ref, UserPayloads.userName(n).toFirestore())").shouldBeEmpty()
        inline("batch.update(ref, built.toFirestore())").shouldBeEmpty()
    }
}
