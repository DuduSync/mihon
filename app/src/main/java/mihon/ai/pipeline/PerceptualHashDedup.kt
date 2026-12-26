package mihon.ai.pipeline

/**
 * Hash perceptual dHash (64 bits) e deduplicacao de baloes em janela deslizante
 * para evitar reprocessar frames iguais e nao repetir falas durante scroll vertical.
 */
object PerceptualHash {

    /**
     * Calcula dHash 9x8 -> 64 bits a partir de um buffer em tons de cinza (0..255).
     */
    fun computeDHash(grayscale: IntArray, width: Int, height: Int): Long {
        require(width >= 2 && height >= 1) { "Dimensoes invalidas: ${width}x$height" }
        require(grayscale.size == width * height) {
            "Tamanho do buffer (${grayscale.size}) != width*height (${width * height})"
        }

        val gridW = 9
        val gridH = 8
        val resized = DoubleArray(gridW * gridH)

        for (gy in 0 until gridH) {
            val sy = ((gy + 0.5) * height / gridH).toInt().coerceIn(0, height - 1)
            for (gx in 0 until gridW) {
                val sx = ((gx + 0.5) * width / gridW).toInt().coerceIn(0, width - 1)
                resized[gy * gridW + gx] = grayscale[sy * width + sx].toDouble()
            }
        }

        var hash = 0L
        var bit = 0
        for (y in 0 until gridH) {
            for (x in 0 until gridW - 1) {
                val left = resized[y * gridW + x]
                val right = resized[y * gridW + x + 1]
                if (left > right) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        return hash
    }

    fun hammingDistance(a: Long, b: Long): Int {
        return java.lang.Long.bitCount(a xor b)
    }

    fun isSimilarFrame(a: Long, b: Long, maxDistance: Int = 5): Boolean {
        return hammingDistance(a, b) <= maxDistance
    }
}

/**
 * Cache de deduplicacao de tela e janela dos ultimos baloes falados no scroll vertical.
 */
class ScrollBubbleDeduplicator(
    private val windowSize: Int = 10,
    private val frameDistanceThreshold: Int = 5,
) {
    init {
        require(windowSize >= 1) { "windowSize deve ser >= 1" }
        require(frameDistanceThreshold >= 0) { "frameDistanceThreshold deve ser >= 0" }
    }

    private var lastFrameHash: Long? = null
    private val recentTexts: ArrayDeque<String> = ArrayDeque()

    fun reset() {
        lastFrameHash = null
        recentTexts.clear()
    }

    /**
     * Retorna true se o frame for praticamente igual ao ultimo processado.
     * Quando retorna false, atualiza automaticamente o ultimo hash salvo.
     */
    fun shouldSkipFrame(currentHash: Long): Boolean {
        val prev = lastFrameHash
        if (prev != null && PerceptualHash.isSimilarFrame(prev, currentHash, frameDistanceThreshold)) {
            return true
        }
        lastFrameHash = currentHash
        return false
    }

    /**
     * Verifica se o texto ja foi falado dentro da janela recente (normalizando caixa/pontuacao).
     */
    fun isDuplicateBubble(text: String): Boolean {
        val key = normalizeKey(text)
        if (key.isEmpty()) return true
        return recentTexts.contains(key)
    }

    /**
     * Registra um balao como falado e retorna true se era novo (false se ja estava na janela).
     */
    fun recordIfNew(text: String): Boolean {
        val key = normalizeKey(text)
        if (key.isEmpty() || recentTexts.contains(key)) return false
        recentTexts.addLast(key)
        while (recentTexts.size > windowSize) {
            recentTexts.removeFirst()
        }
        return true
    }

    fun recentCount(): Int = recentTexts.size

    private fun normalizeKey(text: String): String {
        return text.lowercase()
            .replace(Regex("""[^\p{L}\p{N}\s]"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}
