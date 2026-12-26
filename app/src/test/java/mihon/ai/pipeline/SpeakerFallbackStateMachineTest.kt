package mihon.ai.pipeline

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpeakerFallbackStateMachineTest {

    @Test
    fun `connected bubble reuses previous speaker and skips VLM`() {
        val sm = SpeakerFallbackStateMachine(connectedTolerancePx = 10f)
        val b1 = BubbleBox(100f, 100f, 200f, 180f)
        val b2 = BubbleBox(195f, 170f, 300f, 250f)

        val d1 = sm.resolve(b1, 800f, 1200f, false, Speaker.FEMALE, SpeechKind.FALA, true)
        assertEquals(Speaker.FEMALE, d1.speaker)
        assertFalse(d1.skipVlm)
        assertTrue(sm.shouldSkipVlm(b2))

        val d2 = sm.resolve(b2, 800f, 1200f, false, null, null, false)
        assertEquals(Speaker.FEMALE, d2.speaker)
        assertTrue(d2.skipVlm)
    }

    @Test
    fun `rectangular box near edge without tail becomes narration`() {
        val sm = SpeakerFallbackStateMachine()
        val edgeBox = BubbleBox(5f, 20f, 200f, 100f)

        val d = sm.resolve(edgeBox, 800f, 1200f, isRectangular = true, null, null, hasClearTail = false)
        assertEquals(Speaker.NARRATION, d.speaker)
        assertEquals(SpeechKind.NARRACAO, d.kind)
    }

    @Test
    fun `alternates between two recent characters when tail is unclear`() {
        val sm = SpeakerFallbackStateMachine()
        val b1 = BubbleBox(50f, 50f, 150f, 120f)
        val b2 = BubbleBox(400f, 200f, 500f, 270f)
        val b3 = BubbleBox(50f, 400f, 150f, 470f)

        sm.resolve(b1, 800f, 1200f, false, Speaker.MALE, SpeechKind.FALA, true)
        sm.resolve(b2, 800f, 1200f, false, Speaker.FEMALE, SpeechKind.FALA, true)
        val d3 = sm.resolve(b3, 800f, 1200f, false, null, null, false)

        assertEquals(Speaker.MALE, d3.speaker)
    }

    @Test
    fun `ignore does not overwrite last speaker`() {
        val sm = SpeakerFallbackStateMachine()
        val b1 = BubbleBox(50f, 50f, 150f, 120f)
        val bIgnore = BubbleBox(400f, 200f, 500f, 270f)
        val b3 = BubbleBox(50f, 400f, 150f, 470f)

        sm.resolve(b1, 800f, 1200f, false, Speaker.FEMALE, SpeechKind.FALA, true)
        val dIgnore = sm.resolve(bIgnore, 800f, 1200f, false, Speaker.IGNORE, SpeechKind.FALA, false)
        assertEquals(Speaker.IGNORE, dIgnore.speaker)

        val d3 = sm.resolve(b3, 800f, 1200f, false, null, null, false)
        assertEquals(Speaker.FEMALE, d3.speaker)
    }
}
