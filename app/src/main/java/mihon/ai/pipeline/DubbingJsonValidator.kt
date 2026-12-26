package mihon.ai.pipeline

sealed class ValidationResult {
    data class Valid(val entries: List<DubbingEntry>) : ValidationResult()
    data class Invalid(val error: String) : ValidationResult()
}

data class RetryOutcome(
    val entries: List<DubbingEntry>,
    val attemptsUsed: Int,
    val usedFallback: Boolean,
    val lastError: String? = null,
)

/**
 * Validador sintatico e semantico do JSON retornado pelo VLM (com retry).
 * Implementacao em Kotlin puro (zero dependencia de Android org.json ou libs externas).
 */
object DubbingJsonValidator {

    fun validate(rawOutput: String, expectedIds: Set<Int>): ValidationResult {
        if (rawOutput.isBlank()) {
            return ValidationResult.Invalid("Resposta vazia do modelo")
        }
        val jsonPayload = extractJsonArray(rawOutput)
            ?: return ValidationResult.Invalid("Nenhum array JSON valido encontrado na resposta")

        val parsedObjects = try {
            SimpleJsonArrayParser(jsonPayload).parseRootArray()
        } catch (e: IllegalArgumentException) {
            return ValidationResult.Invalid("Erro de sintaxe JSON: ${e.message}")
        }

        if (expectedIds.isNotEmpty() && parsedObjects.isEmpty()) {
            return ValidationResult.Invalid("Array JSON vazio para ${expectedIds.size} baloes esperados")
        }

        val entries = mutableListOf<DubbingEntry>()
        val seenIds = mutableSetOf<Int>()
        val seenOrders = mutableSetOf<Int>()

        for ((index, obj) in parsedObjects.withIndex()) {
            val ids = parseIds(obj["ids"])
                ?: return ValidationResult.Invalid("Item #$index: campo 'ids' ausente ou invalido")
            if (ids.isEmpty()) {
                return ValidationResult.Invalid("Item #$index: lista 'ids' vazia")
            }

            val speakerRaw = obj["speaker"] as? String
                ?: return ValidationResult.Invalid("Item #$index: campo 'speaker' ausente ou nao string")
            val speaker = Speaker.fromWire(speakerRaw)
                ?: return ValidationResult.Invalid("Item #$index: speaker invalido '$speakerRaw'")

            val kindRaw = obj["kind"] as? String
                ?: return ValidationResult.Invalid("Item #$index: campo 'kind' ausente ou nao string")
            val kind = SpeechKind.fromWire(kindRaw)
                ?: return ValidationResult.Invalid("Item #$index: kind invalido '$kindRaw'")

            val hasClearTail = obj["has_clear_tail"] as? Boolean
                ?: return ValidationResult.Invalid("Item #$index: campo 'has_clear_tail' deve ser booleano")

            val order = (obj["order"] as? Number)?.toInt()
                ?: return ValidationResult.Invalid("Item #$index: campo 'order' deve ser inteiro")
            if (order < 1) {
                return ValidationResult.Invalid("Item #$index: 'order' deve comecar em 1 (recebido $order)")
            }
            if (!seenOrders.add(order)) {
                return ValidationResult.Invalid("Item #$index: 'order' duplicado ($order)")
            }

            for (id in ids) {
                if (!expectedIds.contains(id)) {
                    return ValidationResult.Invalid("Item #$index: id desconhecido ($id)")
                }
                if (!seenIds.add(id)) {
                    return ValidationResult.Invalid("Item #$index: id duplicado ($id)")
                }
            }

            entries.add(
                DubbingEntry(
                    ids = ids,
                    speaker = speaker,
                    kind = kind,
                    hasClearTail = hasClearTail,
                    order = order,
                ),
            )
        }

        val missing = expectedIds - seenIds
        if (missing.isNotEmpty()) {
            return ValidationResult.Invalid("IDs faltando na resposta: ${missing.sorted().joinToString(",")}")
        }

        return ValidationResult.Valid(entries.sortedBy { it.order })
    }

    /**
     * Executa validacao com ate [maxRetries] novas tentativas.
     * Se todas falharem, aciona [fallbackProvider] (heuristica por posicao).
     */
    fun validateWithRetry(
        expectedIds: Set<Int>,
        maxRetries: Int = LfmExtractSchema.MAX_RETRIES,
        invokeVlm: (attempt: Int, previousError: String?) -> String,
        fallbackProvider: () -> List<DubbingEntry>,
    ): RetryOutcome {
        require(maxRetries >= 0) { "maxRetries deve ser >= 0" }
        var lastError: String? = null
        val totalAttempts = maxRetries + 1

        for (attempt in 1..totalAttempts) {
            val raw = invokeVlm(attempt, lastError)
            when (val result = validate(raw, expectedIds)) {
                is ValidationResult.Valid -> {
                    return RetryOutcome(
                        entries = result.entries,
                        attemptsUsed = attempt,
                        usedFallback = false,
                        lastError = null,
                    )
                }
                is ValidationResult.Invalid -> {
                    lastError = result.error
                }
            }
        }

        return RetryOutcome(
            entries = fallbackProvider(),
            attemptsUsed = totalAttempts,
            usedFallback = true,
            lastError = lastError,
        )
    }

    private fun parseIds(value: Any?): List<Int>? {
        return when (value) {
            is Number -> listOf(value.toInt())
            is List<*> -> {
                val out = mutableListOf<Int>()
                for (item in value) {
                    val num = item as? Number ?: return null
                    out.add(num.toInt())
                }
                out
            }
            else -> null
        }
    }

    private fun extractJsonArray(raw: String): String? {
        val fenced = Regex("```(?:json)?\\s*(\\[[\\s\\S]*?\\])\\s*```", RegexOption.IGNORE_CASE)
            .find(raw)
        if (fenced != null) return fenced.groupValues[1].trim()

        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start == -1 || end == -1 || end <= start) return null
        return raw.substring(start, end + 1).trim()
    }

    private class SimpleJsonArrayParser(private val src: String) {
        private var pos = 0

        fun parseRootArray(): List<Map<String, Any?>> {
            skipWs()
            expect('[')
            val items = mutableListOf<Map<String, Any?>>()
            skipWs()
            if (peek() == ']') {
                pos++
                skipWs()
                ensureEnd()
                return items
            }
            while (true) {
                skipWs()
                items.add(parseObject())
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        skipWs()
                        ensureEnd()
                        return items
                    }
                    else -> throw IllegalArgumentException("Esperado ',' ou ']' na posicao $pos")
                }
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = linkedMapOf<String, Any?>()
            skipWs()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                expect(':')
                skipWs()
                map[key] = parseValue()
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Esperado ',' ou '}' na posicao $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = mutableListOf<Any?>()
            skipWs()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                skipWs()
                list.add(parseValue())
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Esperado ',' ou ']' na posicao $pos")
                }
            }
        }

        private fun parseValue(): Any? {
            return when (val c = peek()) {
                '"' -> parseString()
                '{' -> parseObject()
                '[' -> parseArray()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Valor inesperado '$c' na posicao $pos")
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    if (pos >= src.length) throw IllegalArgumentException("Escape incompleto")
                    when (val esc = src[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > src.length) throw IllegalArgumentException("Escape unicode incompleto")
                            val hex = src.substring(pos, pos + 4)
                            sb.append(hex.toInt(16).toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("Escape invalido '\\$esc'")
                    }
                } else {
                    sb.append(c)
                }
            }
            throw IllegalArgumentException("String nao terminada")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek() == '-') pos++
            while (pos < src.length && src[pos].isDigit()) pos++
            if (pos < src.length && src[pos] == '.') {
                pos++
                while (pos < src.length && src[pos].isDigit()) pos++
                return src.substring(start, pos).toDoubleOrNull()
                    ?: throw IllegalArgumentException("Numero invalido na posicao $start")
            }
            val token = src.substring(start, pos)
            if (token.isEmpty() || token == "-") {
                throw IllegalArgumentException("Numero invalido na posicao $start")
            }
            return token.toIntOrNull() ?: token.toLongOrNull()
                ?: throw IllegalArgumentException("Inteiro fora do limite: $token")
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (src.startsWith(literal, pos)) {
                pos += literal.length
                return value
            }
            throw IllegalArgumentException("Esperado '$literal' na posicao $pos")
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun expect(expected: Char) {
            if (pos >= src.length || src[pos] != expected) {
                throw IllegalArgumentException("Esperado '$expected' na posicao $pos")
            }
            pos++
        }

        private fun peek(): Char {
            if (pos >= src.length) throw IllegalArgumentException("Fim inesperado do JSON")
            return src[pos]
        }

        private fun ensureEnd() {
            if (pos != src.length) {
                throw IllegalArgumentException("Caracteres extras apos fim do JSON na posicao $pos")
            }
        }
    }
}
