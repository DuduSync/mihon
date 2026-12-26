package mihon.ai.pipeline

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DubbingJsonValidatorTest {

    @Test
    fun `validates clean JSON array and sorts by order`() {
        val raw = """
            [
              {"ids": [2], "speaker": "male", "kind": "fala", "has_clear_tail": true, "order": 2},
              {"ids": [1], "speaker": "female", "kind": "grito", "has_clear_tail": true, "order": 1}
            ]
        """.trimIndent()

        val result = DubbingJsonValidator.validate(raw, setOf(1, 2))
        assertTrue(result is ValidationResult.Valid)
        val entries = (result as ValidationResult.Valid).entries
        assertEquals(2, entries.size)
        assertEquals(listOf(1), entries[0].ids)
        assertEquals(Speaker.FEMALE, entries[0].speaker)
        assertEquals(SpeechKind.GRITO, entries[0].kind)
        assertEquals(listOf(2), entries[1].ids)
    }

    @Test
    fun `extracts JSON wrapped in markdown code fence`() {
        val raw = """
            Aqui esta o resultado:
            ```json
            [{"ids": 1, "speaker": "narration", "kind": "narracao", "has_clear_tail": false, "order": 1}]
            ```
        """.trimIndent()

        val result = DubbingJsonValidator.validate(raw, setOf(1))
        assertTrue(result is ValidationResult.Valid)
        val entry = (result as ValidationResult.Valid).entries.single()
        assertEquals(listOf(1), entry.ids)
        assertEquals(Speaker.NARRATION, entry.speaker)
    }

    @Test
    fun `rejects unknown speaker or missing expected id`() {
        val badSpeaker = """[{"ids": [1], "speaker": "alien", "kind": "fala", "has_clear_tail": true, "order": 1}]"""
        assertTrue(DubbingJsonValidator.validate(badSpeaker, setOf(1)) is ValidationResult.Invalid)

        val missingId = """[{"ids": [1], "speaker": "male", "kind": "fala", "has_clear_tail": true, "order": 1}]"""
        val res = DubbingJsonValidator.validate(missingId, setOf(1, 2))
        assertTrue(res is ValidationResult.Invalid)
        assertTrue((res as ValidationResult.Invalid).error.contains("2"))
    }

    @Test
    fun `retries up to limit and succeeds on valid attempt`() {
        var calls = 0
        val outcome = DubbingJsonValidator.validateWithRetry(
            expectedIds = setOf(1),
            maxRetries = 3,
            invokeVlm = { attempt, _ ->
                calls = attempt
                if (attempt < 3) "resposta invalida"
                else """[{"ids": [1], "speaker": "male", "kind": "fala", "has_clear_tail": true, "order": 1}]"""
            },
            fallbackProvider = { emptyList() },
        )

        assertFalse(outcome.usedFallback)
        assertEquals(3, calls)
        assertEquals(3, outcome.attemptsUsed)
        assertEquals(1, outcome.entries.size)
    }

    @Test
    fun `uses positional fallback after exhausting retries`() {
        val fallbackEntry = DubbingEntry(listOf(1), Speaker.NARRATION, SpeechKind.NARRACAO, false, 1)
        val outcome = DubbingJsonValidator.validateWithRetry(
            expectedIds = setOf(1),
            maxRetries = 3,
            invokeVlm = { _, _ -> "{not an array}" },
            fallbackProvider = { listOf(fallbackEntry) },
        )

        assertTrue(outcome.usedFallback)
        assertEquals(4, outcome.attemptsUsed)
        assertEquals(listOf(fallbackEntry), outcome.entries)
    }
}
