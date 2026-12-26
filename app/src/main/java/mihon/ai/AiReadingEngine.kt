package mihon.ai

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.core.common.ai.AiBackend
import mihon.core.common.ai.AiModel
import org.json.JSONArray
import org.json.JSONObject

/**
 * Catálogo dos modelos de visão baixados sob demanda.
 * Nada de modelo embutido no APK, o download só acontece quando a pessoa pede.
 */
object AiModelCatalog {

    data class ModelFile(
        val fileName: String,
        val url: String,
        val approxSizeMb: Int,
    )

    data class ModelInfo(
        val model: AiModel,
        val displayName: String,
        val description: String,
        val files: List<ModelFile>,
    ) {
        val totalSizeMb: Int get() = files.sumOf { it.approxSizeMb }
    }

    val models: List<ModelInfo> = listOf(
        ModelInfo(
            model = AiModel.LFM_450M,
            displayName = "LFM2.5-VL-450M-Extract",
            description = "Equilibrado, feito para extrair JSON estruturado da imagem, 98,9% de JSON válido no benchmark do fabricante",
            files = listOf(
                ModelFile(
                    fileName = "LFM2.5-VL-450M-Extract-Q4_K_M.gguf",
                    url = "https://huggingface.co/LiquidAI/LFM2.5-VL-450M-Extract-GGUF/resolve/main/" +
                        "LFM2.5-VL-450M-Extract-Q4_K_M.gguf",
                    approxSizeMb = 219,
                ),
                ModelFile(
                    fileName = "mmproj-LFM2.5-VL-450M-Extract-F16.gguf",
                    url = "https://huggingface.co/LiquidAI/LFM2.5-VL-450M-Extract-GGUF/resolve/main/" +
                        "mmproj-LFM2.5-VL-450M-Extract-F16.gguf",
                    approxSizeMb = 181,
                ),
            ),
        ),
        ModelInfo(
            model = AiModel.SMOL_256M,
            displayName = "SmolVLM2-256M",
            description = "Leve, para aparelho fraco, erra mais quem está falando",
            files = listOf(
                ModelFile(
                    fileName = "SmolVLM2-256M-Video-Instruct-Q8_0.gguf",
                    url = "https://huggingface.co/ggml-org/SmolVLM2-256M-Video-Instruct-GGUF/resolve/main/" +
                        "SmolVLM2-256M-Video-Instruct-Q8_0.gguf",
                    approxSizeMb = 175,
                ),
                ModelFile(
                    fileName = "mmproj-SmolVLM2-256M-Video-Instruct-Q8_0.gguf",
                    url = "https://huggingface.co/ggml-org/SmolVLM2-256M-Video-Instruct-GGUF/resolve/main/" +
                        "mmproj-SmolVLM2-256M-Video-Instruct-Q8_0.gguf",
                    approxSizeMb = 104,
                ),
            ),
        ),
    )

    fun info(model: AiModel): ModelInfo = models.first { it.model == model }

    fun modelDir(context: Context, model: AiModel): File {
        return File(context.filesDir, "ai-models/${model.name.lowercase()}").apply { mkdirs() }
    }

    fun isDownloaded(context: Context, model: AiModel): Boolean {
        val dir = modelDir(context, model)
        return info(model).files.all { File(dir, it.fileName).length() > 1_000_000 }
    }

    fun downloadedSizeMb(context: Context, model: AiModel): Long {
        val dir = modelDir(context, model)
        return info(model).files.sumOf { File(dir, it.fileName).length() } / 1_000_000
    }
}

object AiModelDownloader {

    /**
     * Baixa os arquivos do modelo com progresso de 0 a 100.
     * Arquivo parcial fica com sufixo .part e só vira definitivo no fim,
     * para download interrompido nunca parecer modelo pronto.
     */
    suspend fun download(
        context: Context,
        model: AiModel,
        onProgress: (Int) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val info = AiModelCatalog.info(model)
            val dir = AiModelCatalog.modelDir(context, model)
            val totalBytes = info.files.sumOf { it.approxSizeMb.toLong() * 1_000_000 }
            var doneBytes = 0L
            for (file in info.files) {
                val target = File(dir, file.fileName)
                if (target.length() > 1_000_000) {
                    doneBytes += target.length()
                    continue
                }
                val part = File(dir, file.fileName + ".part")
                val connection = URL(file.url).openConnection() as HttpURLConnection
                connection.instanceFollowRedirects = true
                connection.connectTimeout = 30_000
                connection.readTimeout = 60_000
                connection.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            doneBytes += read
                            if (totalBytes > 0) {
                                onProgress(((doneBytes * 100) / totalBytes).toInt().coerceIn(0, 100))
                            }
                        }
                    }
                }
                check(part.renameTo(target)) { "Não consegui finalizar ${file.fileName}" }
            }
            onProgress(100)
        }
    }
}

/** Caixa de texto do OCR, com posição na página capturada. */
data class OcrBox(
    val id: Int,
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

enum class Speaker {
    FEMALE,
    MALE,
    NARRATION,
    IGNORE,
}

data class SpeechSegment(
    val ids: List<Int>,
    val speaker: Speaker,
)

/**
 * Validador do JSON de dublagem que o modelo devolve.
 * Sintaxe sozinha não basta, o primeiro teste real devolveu JSON válido
 * perdendo caixa e dividindo balão, então aqui todo id precisa aparecer
 * exatamente uma vez e o speaker precisa estar no conjunto fechado.
 */
object AiJsonValidator {

    sealed interface Result {
        data class Valid(val segments: List<SpeechSegment>) : Result
        data class Invalid(val error: String) : Result
    }

    fun validate(raw: String, boxes: List<OcrBox>): Result {
        val jsonText = raw.substring(raw.indexOf('[').takeIf { it >= 0 } ?: return invalid("sem JSON"))
        val array = try {
            JSONArray(jsonText)
        } catch (e: Exception) {
            return invalid("JSON não parseável: ${e.message}")
        }
        val segments = mutableListOf<SpeechSegment>()
        val seen = mutableSetOf<Int>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: return invalid("item $i não é objeto")
            val idsArray = obj.optJSONArray("ids") ?: return invalid("item $i sem ids")
            val ids = mutableListOf<Int>()
            for (j in 0 until idsArray.length()) {
                val id = idsArray.optInt(j, -1)
                if (id < 0) return invalid("id inválido no item $i")
                if (!seen.add(id)) return invalid("id $id duplicado")
                ids.add(id)
            }
            if (ids.isEmpty()) return invalid("item $i com ids vazio")
            val speaker = when (obj.optString("speaker").lowercase()) {
                "female" -> Speaker.FEMALE
                "male" -> Speaker.MALE
                "narration" -> Speaker.NARRATION
                "ignore" -> Speaker.IGNORE
                else -> return invalid("speaker fora do conjunto no item $i")
            }
            segments.add(SpeechSegment(ids, speaker))
        }
        val expected = boxes.map { it.id }.toSet()
        val missing = expected - seen
        if (missing.isNotEmpty()) return invalid("ids faltando: ${missing.sorted()}")
        val unknown = seen - expected
        if (unknown.isNotEmpty()) return invalid("ids desconhecidos: ${unknown.sorted()}")
        return Result.Valid(segments)
    }

    private fun invalid(error: String): Result = Result.Invalid(error)
}

/**
 * Filtro do lixo que a scan cola na página: site da fonte, crédito,
 * link e número de página. Repetição na mesma posição entre páginas
 * entra pelo conjunto [repeatedTexts] que o chamador mantém.
 */
object AiScanFilter {

    private val junkPatterns = listOf(
        Regex("""https?://\S+""", RegexOption.IGNORE_CASE),
        Regex("""www\.\S+""", RegexOption.IGNORE_CASE),
        Regex("""\S+\.(com|net|org|io|online|site|xyz)\b""", RegexOption.IGNORE_CASE),
        Regex("""discord\.gg/\S+""", RegexOption.IGNORE_CASE),
        Regex("""^\s*\d+\s*/\s*\d+\s*$"""),
        Regex("""^\s*p[aá]gina\s+\d+\s*$""", RegexOption.IGNORE_CASE),
    )

    fun isJunk(text: String, repeatedTexts: Set<String> = emptySet()): Boolean {
        val normalized = text.trim().lowercase()
        if (normalized.isEmpty()) return true
        if (normalized in repeatedTexts) return true
        return junkPatterns.any { it.containsMatchIn(text) }
    }
}

/**
 * Ordem heurística de reserva quando o modelo falha nas tentativas:
 * leitura de cima para baixo, da direita para a esquerda dentro da faixa,
 * que é o sentido clássico do mangá, com voz de narração como padrão.
 */
object AiHeuristicOrder {

    fun order(boxes: List<OcrBox>): List<SpeechSegment> {
        val sorted = boxes.sortedWith(
            compareBy<OcrBox> { it.top / 120 }.thenByDescending { it.left },
        )
        return sorted.map { SpeechSegment(listOf(it.id), Speaker.NARRATION) }
    }
}

/**
 * Contrato do motor de visão. A implementação nativa com llama.cpp via JNI
 * entra atrás desta interface, o restante do pipeline não muda.
 */
interface AiVisionEngine {
    suspend fun judgePage(
        pageImagePath: String,
        boxes: List<OcrBox>,
        previousError: String?,
    ): String
}

object AiPipeline {

    const val MAX_ATTEMPTS = 3

    /**
     * Pede o julgamento ao modelo, valida, e em caso de JSON inválido
     * refaz a requisição mostrando o erro. Esgotadas as tentativas,
     * cai para a heurística para a leitura nunca travar.
     */
    suspend fun judge(
        engine: AiVisionEngine,
        pageImagePath: String,
        boxes: List<OcrBox>,
    ): List<SpeechSegment> {
        var lastError: String? = null
        repeat(MAX_ATTEMPTS) {
            val raw = runCatching { engine.judgePage(pageImagePath, boxes, lastError) }
                .getOrElse { lastError = it.message; return@repeat }
            when (val result = AiJsonValidator.validate(raw, boxes)) {
                is AiJsonValidator.Result.Valid -> return result.segments
                is AiJsonValidator.Result.Invalid -> lastError = result.error
            }
        }
        return AiHeuristicOrder.order(boxes)
    }

    /**
     * Schema plano declarado como lista YAML, que é o formato que o
     * LFM2.5-VL-450M-Extract foi treinado para seguir. A inferência
     * precisa rodar com decodificação greedy, temperatura 0, imagem
     * única e turno único, como manda o model card.
     */
    fun buildPrompt(boxes: List<OcrBox>, previousError: String?): String {
        val listing = boxes.joinToString("\n") { "- id: ${it.id}\n  text: \"${it.text}\"" }
        val retry = previousError?.let {
            "\nA resposta anterior foi rejeitada pelo validador: $it. Corrija."
        } ?: ""
        return "Extraia da imagem os balões numerados e devolva JSON plano.\n" +
            "Campos:\n" +
            "- ids: lista de números das caixas que formam a mesma fala\n" +
            "- speaker: um de [female, male, narration, ignore]\n" +
            "- order: posição na ordem de leitura, começando em 1\n" +
            "Caixas do OCR:\n$listing\n" +
            "Todo id aparece exatamente uma vez. ignore é só para lixo da scan, " +
            "site, crédito e número de página. Responda somente o JSON.$retry"
    }
}

/**
 * Benchmark no aparelho. Nesta entrega a medição real é a da CPU com carga
 * de matriz no tamanho do modelo, GPU e NPU são detectadas e reportadas
 * como indisponíveis até o backend nativo do llama.cpp entrar no APK,
 * sem inventar número para elas.
 */
object AiBenchmark {

    data class Result(
        val backend: AiBackend,
        val available: Boolean,
        val tokensPerSecond: Double?,
        val note: String,
    )

    fun detectNpu(): Boolean {
        // Hexagon aparece como dispositivo DSP nos Snapdragon recentes.
        return File("/dev/adsprpc-smd").exists() || File("/dev/fastrpc-adsp").exists()
    }

    fun detectGpu(context: Context): Boolean {
        return context.packageManager.hasSystemFeature("android.hardware.vulkan.version") ||
            File("/dev/kgsl-3d0").exists()
    }

    suspend fun runCpu(): Result = withContext(Dispatchers.Default) {
        val size = 256
        val a = FloatArray(size * size) { (it % 97) / 97f }
        val b = FloatArray(size * size) { (it % 89) / 89f }
        val c = FloatArray(size * size)
        // Aquecimento curto para a medição não pegar o processador frio.
        repeat(2) { multiply(a, b, c, size) }
        val rounds = 6
        val start = System.nanoTime()
        repeat(rounds) { multiply(a, b, c, size) }
        val seconds = (System.nanoTime() - start) / 1e9
        val flops = 2.0 * size * size * size * rounds
        val gflops = flops / seconds / 1e9
        Result(
            backend = AiBackend.CPU,
            available = true,
            tokensPerSecond = null,
            note = "CPU medida neste aparelho: %.1f GFLOPS em matriz %dx%d".format(gflops, size, size),
        )
    }

    private fun multiply(a: FloatArray, b: FloatArray, c: FloatArray, size: Int) {
        for (i in 0 until size) {
            for (k in 0 until size) {
                val aik = a[i * size + k]
                val rowB = k * size
                val rowC = i * size
                for (j in 0 until size) {
                    c[rowC + j] += aik * b[rowB + j]
                }
            }
        }
    }

    fun unavailable(backend: AiBackend, detected: Boolean): Result {
        return Result(
            backend = backend,
            available = false,
            tokensPerSecond = null,
            note = if (detected) {
                "Hardware detectado, backend nativo ainda não entrou nesta build"
            } else {
                "Não detectado neste aparelho"
            },
        )
    }
}

/** Monta o JSON de configuração que a tela mostra e o pipeline consome. */
object AiReadingConfig {

    fun toJson(
        model: AiModel,
        backend: AiBackend,
        femaleVoice: String,
        maleVoice: String,
    ): String {
        return JSONObject()
            .put("model", model.name)
            .put("backend", backend.name)
            .put("femaleVoice", femaleVoice)
            .put("maleVoice", maleVoice)
            .toString()
    }
}

/** Sentido de leitura, configurável por obra. */
enum class ReadingDirection {
    /** Mangá japonês: faixas de cima para baixo, dentro da faixa da direita para a esquerda. */
    RIGHT_TO_LEFT,

    /** Webtoon e manhwa: cima para baixo, esquerda para a direita. */
    TOP_TO_BOTTOM,
}

/**
 * Ordem de leitura 100% no código, com tolerância vertical para balões
 * desalinhados na mesma faixa. O VLM não decide ordem, só falante e tipo.
 */
object AiReadingOrder {

    fun sort(boxes: List<OcrBox>, direction: ReadingDirection, verticalTolerancePx: Int = 120): List<OcrBox> {
        return when (direction) {
            ReadingDirection.RIGHT_TO_LEFT -> boxes.sortedWith(
                compareBy<OcrBox> { it.top / verticalTolerancePx }.thenByDescending { it.left },
            )
            ReadingDirection.TOP_TO_BOTTOM -> boxes.sortedWith(
                compareBy<OcrBox> { it.top / verticalTolerancePx }.thenBy { it.left },
            )
        }
    }
}

enum class SpeechKind {
    FALA,
    PENSAMENTO,
    GRITO,
    SUSSURRO,
    NARRACAO,
}

/**
 * Schema plano enxuto por balão, no formato que o Extract segue:
 * falante com enum fechado, tipo, e tem_rabicho_claro como válvula
 * de escape. Sem rabicho claro, o fallback assume em vez de chutar.
 */
data class BalloonJudgment(
    val id: Int,
    val speaker: Speaker,
    val kind: SpeechKind,
    val hasClearTail: Boolean,
)

/**
 * Máquina de estados de fallback: balão conectado repete o último
 * falante sem chamar o VLM, balão quadrado de borda vira narrador,
 * e bate e volta alterna entre os dois últimos personagens.
 */
class AiFallbackState {

    var lastSpeaker: Speaker? = null
        private set
    private val recentSpeakers = ArrayDeque<Speaker>()

    fun resolve(judgment: BalloonJudgment, connectedToPrevious: Boolean, squareBorderBox: Boolean): Speaker {
        val resolved = when {
            squareBorderBox -> Speaker.NARRATION
            connectedToPrevious && lastSpeaker != null -> lastSpeaker!!
            judgment.hasClearTail -> judgment.speaker
            judgment.speaker != Speaker.IGNORE -> judgment.speaker
            recentSpeakers.size >= 2 -> recentSpeakers.first { it != lastSpeaker }
            else -> lastSpeaker ?: Speaker.NARRATION
        }
        if (resolved != Speaker.IGNORE) {
            lastSpeaker = resolved
            recentSpeakers.remove(resolved)
            recentSpeakers.addLast(resolved)
            while (recentSpeakers.size > 2) recentSpeakers.removeFirst()
        }
        return resolved
    }
}

/** Limpeza do texto do OCR antes de mandar para a voz. */
object AiTextCleanup {

    fun clean(raw: String): String {
        var text = raw
            .replace(Regex("""(\w)-\s+(\w)"""), "$1$2")
            .replace(Regex("""\.{4,}"""), "...")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (text.isNotEmpty() && text.last().isLetterOrDigit()) text += "."
        return text
    }

    /** Onomatopeia fora de balão não é narrada por padrão. */
    fun isOnomatopoeia(text: String): Boolean {
        val letters = text.filter { it.isLetter() }
        return letters.length in 2..12 && letters.all { it.isUpperCase() } &&
            !text.contains(' ')
    }
}

/**
 * Cache por hash perceptual simples da página e janela dos últimos
 * balões no scroll vertical, para não redublar o que já tocou.
 */
class AiPageCache(private val maxEntries: Int = 32) {

    private val seen = LinkedHashMap<Long, List<SpeechSegment>>()

    fun perceptualHash(grayPixels: IntArray): Long {
        if (grayPixels.isEmpty()) return 0
        val average = grayPixels.average()
        var hash = 0L
        for (i in 0 until minOf(64, grayPixels.size)) {
            if (grayPixels[i * grayPixels.size / 64] > average) hash = hash or (1L shl i)
        }
        return hash
    }

    fun get(hash: Long): List<SpeechSegment>? = seen[hash]

    fun put(hash: Long, segments: List<SpeechSegment>) {
        seen[hash] = segments
        while (seen.size > maxEntries) seen.remove(seen.keys.first())
    }
}

/**
 * Fila assíncrona de falas com pré-síntese da próxima e cancelamento
 * ao virar a página. A síntese em si entra com o motor de voz nativo,
 * aqui fica o contrato e a ordem, com pausa humana entre balões.
 */
class AiSpeechQueue(
    private val pauseBetweenBalloonsMs: Long = 350,
) {
    data class QueuedSpeech(val segment: SpeechSegment, val text: String, val pageId: String)

    private val queue = ArrayDeque<QueuedSpeech>()
    var currentPageId: String? = null
        private set

    fun enqueue(pageId: String, speeches: List<QueuedSpeech>) {
        if (pageId != currentPageId) {
            queue.clear()
            currentPageId = pageId
        }
        queue.addAll(speeches)
    }

    fun next(): QueuedSpeech? = queue.removeFirstOrNull()

    fun peekNext(): QueuedSpeech? = queue.firstOrNull()

    fun cancelPage(pageId: String) {
        if (pageId == currentPageId) queue.clear()
    }

    fun pauseMs(): Long = pauseBetweenBalloonsMs
}
