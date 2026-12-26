package mihon.ai.pipeline

/**
 * Ordena baloes 100% no codigo (sem delegar ordem de leitura ao VLM).
 *
 * - MANGA_RTL: agrupa em faixas horizontais (tolerancia em Y) -> cima para baixo,
 *   e dentro de cada faixa ordena da direita para a esquerda.
 * - WEBTOON_VERTICAL: ordena estritamente de cima para baixo (esquerda para direita em empate).
 */
object ReadingOrderSorter {

    fun sort(
        bubbles: List<OcrBubble>,
        direction: ReadingDirection = ReadingDirection.MANGA_RTL,
        rowTolerancePx: Float? = null,
    ): List<OcrBubble> {
        if (bubbles.size <= 1) return bubbles

        return when (direction) {
            ReadingDirection.WEBTOON_VERTICAL -> {
                bubbles.sortedWith(
                    compareBy<OcrBubble> { it.box.top }
                        .thenBy { it.box.left },
                )
            }
            ReadingDirection.MANGA_RTL -> {
                val tolerance = rowTolerancePx ?: computeAdaptiveRowTolerance(bubbles)
                val byTop = bubbles.sortedBy { it.box.centerY }
                val rows = mutableListOf<MutableList<OcrBubble>>()

                for (bubble in byTop) {
                    val lastRow = rows.lastOrNull()
                    if (lastRow == null) {
                        rows.add(mutableListOf(bubble))
                    } else {
                        val rowCenterY = lastRow.map { it.box.centerY }.average().toFloat()
                        if (kotlin.math.abs(bubble.box.centerY - rowCenterY) <= tolerance) {
                            lastRow.add(bubble)
                        } else {
                            rows.add(mutableListOf(bubble))
                        }
                    }
                }

                rows.flatMap { row ->
                    row.sortedWith(
                        compareByDescending<OcrBubble> { it.box.centerX }
                            .thenBy { it.box.centerY },
                    )
                }
            }
        }
    }

    /**
     * Gera entries de fallback deterministico por posicao caso o VLM esgote os retries.
     */
    fun buildPositionalFallback(
        bubbles: List<OcrBubble>,
        direction: ReadingDirection,
        pageWidth: Float,
        pageHeight: Float,
        stateMachine: SpeakerFallbackStateMachine = SpeakerFallbackStateMachine(),
    ): List<DubbingEntry> {
        stateMachine.reset()
        return sort(bubbles, direction).mapIndexed { index, bubble ->
            val decision = stateMachine.resolve(
                box = bubble.box,
                pageWidth = pageWidth,
                pageHeight = pageHeight,
                isRectangular = bubble.isRectangular,
                predictedSpeaker = null,
                predictedKind = null,
                hasClearTail = false,
            )
            DubbingEntry(
                ids = listOf(bubble.id),
                speaker = decision.speaker,
                kind = decision.kind,
                hasClearTail = false,
                order = index + 1,
            )
        }
    }

    private fun computeAdaptiveRowTolerance(bubbles: List<OcrBubble>): Float {
        val heights = bubbles.map { it.box.height }.filter { it > 0f }.sorted()
        if (heights.isEmpty()) return 40f
        val median = heights[heights.size / 2]
        return (median * 0.6f).coerceAtLeast(12f)
    }
}
