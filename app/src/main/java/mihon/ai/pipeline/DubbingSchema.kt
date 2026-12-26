package mihon.ai.pipeline

/**
 * Schema plano oficial e contratos compartilhados da pipeline Mihon AI.
 *
 * Alinhado com CONTEXTO-MIHON-AI.md:
 * - Modelo equilibrado: LiquidAI/LFM2.5-VL-450M-Extract (GGUF, Q4_K_M padrao)
 * - Temperatura fixa: 0.0
 * - Nenhum arquivo PyTorch (.pt) deve rodar no celular.
 */
enum class Speaker(val wireValue: String) {
    FEMALE("female"),
    MALE("male"),
    NARRATION("narration"),
    IGNORE("ignore"),
    ;

    companion object {
        fun fromWire(raw: String): Speaker? {
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

enum class SpeechKind(val wireValue: String) {
    FALA("fala"),
    PENSAMENTO("pensamento"),
    GRITO("grito"),
    SUSSURRO("sussurro"),
    NARRACAO("narracao"),
    ;

    companion object {
        fun fromWire(raw: String): SpeechKind? {
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

enum class ReadingDirection {
    /** Manga japones: cima -> baixo, direita -> esquerda em faixas horizontais. */
    MANGA_RTL,

    /** Webtoon / manhwa vertical: cima -> baixo, esquerda -> direita em empate. */
    WEBTOON_VERTICAL,
}

data class BubbleBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    init {
        require(right >= left) { "right ($right) must be >= left ($left)" }
        require(bottom >= top) { "bottom ($bottom) must be >= top ($top)" }
    }

    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val area: Float get() = width * height

    fun overlaps(other: BubbleBox, tolerancePx: Float = 0f): Boolean {
        return !(
            right + tolerancePx < other.left ||
                other.right + tolerancePx < left ||
                bottom + tolerancePx < other.top ||
                other.bottom + tolerancePx < top
            )
    }

    fun isNearEdge(pageWidth: Float, pageHeight: Float, marginRatio: Float = 0.04f): Boolean {
        if (pageWidth <= 0f || pageHeight <= 0f) return false
        val mx = pageWidth * marginRatio
        val my = pageHeight * marginRatio
        return left <= mx || top <= my || right >= pageWidth - mx || bottom >= pageHeight - my
    }
}

data class OcrBubble(
    val id: Int,
    val box: BubbleBox,
    val text: String,
    val isRectangular: Boolean = false,
)

data class DubbingEntry(
    val ids: List<Int>,
    val speaker: Speaker,
    val kind: SpeechKind,
    val hasClearTail: Boolean,
    val order: Int,
)

object LfmExtractSchema {
    const val DEFAULT_MODEL_ID: String = "LiquidAI/LFM2.5-VL-450M-Extract-GGUF"
    const val DEFAULT_QUANTIZATION: String = "Q4_K_M"
    const val TEMPERATURE: Double = 0.0
    const val MAX_RETRIES: Int = 3

    /**
     * Schema plano em YAML para uso com LiquidAI/LFM2.5-VL-450M-Extract.
     * Sem aninhamento profundo para maximizar aderencia estrutural em 450M.
     */
    const val YAML_SCHEMA: String = """
type: array
items:
  type: object
  required: [ids, speaker, kind, has_clear_tail, order]
  properties:
    ids:
      type: array
      items:
        type: integer
      description: IDs numericos dos baloes pertencentes a mesma fala
    speaker:
      type: string
      enum: [female, male, narration, ignore]
    kind:
      type: string
      enum: [fala, pensamento, grito, sussurro, narracao]
    has_clear_tail:
      type: boolean
    order:
      type: integer
      minimum: 1
"""

    fun buildPrompt(
        bubbles: List<OcrBubble>,
        direction: ReadingDirection,
        previousValidationError: String? = null,
    ): String {
        val dirLabel = when (direction) {
            ReadingDirection.MANGA_RTL -> "manga japones (direita para esquerda, cima para baixo)"
            ReadingDirection.WEBTOON_VERTICAL -> "webtoon vertical (cima para baixo)"
        }
        val lines = bubbles.joinToString(separator = "\n") { b ->
            "- id=${b.id} | text=\"${b.text.replace("\"", "'")}\""
        }
        val retryHint = if (!previousValidationError.isNullOrBlank()) {
            "\nA tentativa anterior foi invalida ($previousValidationError). Corrija e responda apenas o JSON valido.\n"
        } else {
            ""
        }
        return """
Classifique quem fala em cada balao numerado na imagem ($dirLabel).
Nao transcreva o texto novamente; apenas atribua falante, tipo e se ha rabicho claro.
Responda APENAS com um array JSON valido seguindo exatamente este schema YAML:
$YAML_SCHEMA
Baloes do OCR:
$lines
$retryHint""".trim()
    }
}
