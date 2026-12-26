package mihon.ai.pipeline

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PerceptualHashDedupTest {

    @Test
    fun `identical gradients produce zero hamming distance`() {
        val img = IntArray(9 * 8) { idx -> (idx % 9) * 28 }
        val h1 = PerceptualHash.computeDHash(img, 9, 8)
        val h2 = PerceptualHash.computeDHash(img.copyOf(), 9, 8)
        assertEquals(0, PerceptualHash.hammingDistance(h1, h2))
        assertTrue(PerceptualHash.isSimilarFrame(h1, h2))
    }

    @Test
    fun `inverted image produces large hamming distance`() {
        val img = IntArray(9 * 8) { idx -> (idx % 9) * 28 }
        val inv = IntArray(9 * 8) { idx -> 255 - img[idx] }
        val h1 = PerceptualHash.computeDHash(img, 9, 8)
        val h2 = PerceptualHash.computeDHash(inv, 9, 8)
        assertTrue(PerceptualHash.hammingDistance(h1, h2) > 20)
        assertFalse(PerceptualHash.isSimilarFrame(h1, h2))
    }

    @Test
    fun `scroll deduplicator skips repeated frames and enforces sliding window of 10`() {
        val dedup = ScrollBubbleDeduplicator(windowSize = 10, frameDistanceThreshold = 5)
        val h1 = 0b101010L
        assertFalse(dedup.shouldSkipFrame(h1))
        assertTrue(dedup.shouldSkipFrame(h1))

        assertTrue(dedup.recordIfNew("Ola, mundo!"))
        assertFalse(dedup.recordIfNew("ola mundo"))

        for (i in 1..10) {
            assertTrue(dedup.recordIfNew("Fala numero $i"))
        }
        assertEquals(10, dedup.recentCount())
        // A primeira fala saiu da janela de 10.
        assertFalse(dedup.isDuplicateBubble("Ola, mundo!"))
    }
}
