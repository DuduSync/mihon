package mihon.ai.pipeline

/**
 * Limpeza de texto de OCR e filtro de lixo de scan / onomatopeias soltas antes do TTS.
 */
object OcrTextCleaner {

    private val urlRegex = Regex("""(?:https?://|www\.)\S+""", RegexOption.IGNORE_CASE)
    private val domainRegex = Regex(
        """\b[a-z0-9-]+\.(?:com|net|org|br|io|tv|cc|me|gg|xyz|top|site|online)(?:/\S*)?\b""",
        RegexOption.IGNORE_CASE,
    )
    private val scanJunkKeywords = listOf(
        "discord.gg",
        "discord",
        "traducao:",
        "tradução:",
        "tradutor:",
        "revisor:",
        "revisao:",
        "revisão:",
        "typesetter",
        "typer:",
        "cleaner:",
        "redrawer",
        "edicao:",
        "edição:",
        "scanlation",
        "acesse nosso site",
        "leia em",
        "leia primeiro",
        "apoie o autor",
        "creditos",
        "créditos",
    )

    private val knownSfx = setOf(
        "sfx", "boom", "bam", "pow", "bang", "crash", "smash", "thud", "slam",
        "krakk", "crack", "snap", "swoosh", "whoosh", "zoom", "shing", "slash",
        "splash", "drip", "tap", "click", "clack", "creak", "rumble", "gasp",
        "vroom", "zap", "puff", "poof", "ding", "dong", "ring", "buzz",
        "bumm", "cabum", "kaboom", "tum", "plaft", "chuack", "vupt", "vrumm",
        "glub", "crrack", "zuum", "fshh", "tss", "psss", "bzz", "grrr",
    )

    private val hyphenBreakRegex = Regex("""([\p{L}]+)-\s*\n\s*([\p{L}]+)""")
    private val spacedEllipsisRegex = Regex("""(?:\.\s*){3,}""")
    private val duplicateExclamationRegex = Regex("""!{2,}""")
    private val duplicateQuestionRegex = Regex("""\?{2,}""")
    private val multiSpaceRegex = Regex("""\s+""")
    private val pageNumberRegex = Regex("""^(?:pag(?:e|\.|ina)?\s*)?\d{1,4}(?:\s*/\s*\d{1,4})?$""", RegexOption.IGNORE_CASE)
    private val lettersOnlyRegex = Regex("""[\p{L}]""")

    /**
     * Retorna o texto limpo pronto para sintese no Pokka Mini,
     * ou `null` quando o balao deve ser descartado (lixo de scan, numero de pagina ou SFX solto).
     */
    fun cleanAndFilter(rawText: String): String? {
        if (rawText.isBlank()) return null

        // 1. Junta palavras quebradas com hifen de fim de linha.
        var text = hyphenBreakRegex.replace(rawText) { m ->
            m.groupValues[1] + m.groupValues[2]
        }

        // 2. Normaliza quebras de linha e espacos.
        text = text.replace("\r\n", " ")
            .replace("\n", " ")
            .replace("\r", " ")
            .replace("\u00A0", " ")
        text = multiSpaceRegex.replace(text, " ").trim()

        if (text.isEmpty()) return null
        if (isScanJunk(text)) return null
        if (pageNumberRegex.matches(text)) return null

        // 3. Normaliza reticencias e pontuacao repetida.
        text = text.replace("…", "...")
        text = spacedEllipsisRegex.replace(text, "...")
        text = duplicateExclamationRegex.replace(text, "!")
        text = duplicateQuestionRegex.replace(text, "?")
        text = text.replace(Regex("""\s+([,.!?;:])"""), "$1")
        text = multiSpaceRegex.replace(text, " ").trim()

        if (text.isEmpty()) return null
        if (!lettersOnlyRegex.containsMatchIn(text)) return null
        if (isStandaloneSfx(text)) return null

        return text
    }

    fun isScanJunk(text: String): Boolean {
        val lower = text.lowercase()
        if (urlRegex.containsMatchIn(lower)) return true
        if (domainRegex.containsMatchIn(lower)) return true
        return scanJunkKeywords.any { lower.contains(it) }
    }

    fun isStandaloneSfx(text: String): Boolean {
        val stripped = text.lowercase()
            .replace(Regex("""[^\p{L}\s]"""), "")
            .trim()
        if (stripped.isEmpty()) return true

        val words = stripped.split(multiSpaceRegex)
        if (words.size == 1 && knownSfx.contains(words[0])) return true

        // Onomatopeia com letra repetida 3+ vezes em palavra unica (ex.: "aaargh" nao, mas "zzzz", "hmmm", "grrr").
        if (words.size == 1 && words[0].length <= 6) {
            val w = words[0]
            if (Regex("""^(.)\1{2,}$""").matches(w)) return true
        }
        return false
    }
}
