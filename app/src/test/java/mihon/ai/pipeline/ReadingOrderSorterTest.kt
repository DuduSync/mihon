package mihon.ai.pipeline

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReadingOrderSorterTest {

    @Test
    fun `manga RTL sorts top to bottom and right to left within row`() {
        val topLeft = OcrBubble(1, BubbleBox(10f, 50f, 110f, 150f), "esq cima")
        val topRight = OcrBubble(2, BubbleBox(300f, 60f, 400f, 160f), "dir cima")
        val bottomLeft = OcrBubble(3, BubbleBox(20f, 400f, 120f, 500f), "esq baixo")
        val bottomRight = OcrBubble(4, BubbleBox(310f, 410f, 410f, 510f), "dir baixo")

        val ordered = ReadingOrderSorter.sort(
            listOf(bottomLeft, topLeft, bottomRight, topRight),
            ReadingDirection.MANGA_RTL,
        )
        assertEquals(listOf(2, 1, 4, 3), ordered.map { it.id })
    }

    @Test
    fun `webtoon vertical sorts strictly top to bottom`() {
        val b1 = OcrBubble(1, BubbleBox(250f, 100f, 350f, 200f), "primeiro")
        val b2 = OcrBubble(2, BubbleBox(50f, 350f, 150f, 450f), "segundo")
        val b3 = OcrBubble(3, BubbleBox(200f, 600f, 300f, 700f), "terceiro")

        val ordered = ReadingOrderSorter.sort(
            listOf(b3, b1, b2),
            ReadingDirection.WEBTOON_VERTICAL,
        )
        assertEquals(listOf(1, 2, 3), ordered.map { it.id })
    }

    @Test
    fun `positional fallback produces sequential 1-based orders`() {
        val bubbles = listOf(
            OcrBubble(10, BubbleBox(10f, 10f, 150f, 80f), "Narracao", isRectangular = true),
            OcrBubble(20, BubbleBox(300f, 200f, 420f, 280f), "Oi!"),
        )
        val entries = ReadingOrderSorter.buildPositionalFallback(
            bubbles = bubbles,
            direction = ReadingDirection.MANGA_RTL,
            pageWidth = 500f,
            pageHeight = 800f,
        )
        assertEquals(listOf(1, 2), entries.map { it.order })
        assertEquals(Speaker.NARRATION, entries[0].speaker)
    }
}
