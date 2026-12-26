package mihon.ai

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.ai.pipeline.BubbleBox
import mihon.ai.pipeline.DubbingEntry
import mihon.ai.pipeline.DubbingJsonValidator
import mihon.ai.pipeline.LfmExtractSchema
import mihon.ai.pipeline.OcrBubble
import mihon.ai.pipeline.OcrTextCleaner
import mihon.ai.pipeline.PerceptualHash
import mihon.ai.pipeline.ReadingDirection as PipelineReadingDirection
import mihon.ai.pipeline.ReadingOrderSorter
import mihon.ai.pipeline.Speaker as PipelineSpeaker
import mihon.ai.pipeline.SpeakerFallbackStateMachine
import mihon.ai.pipeline.SpeechKind as PipelineSpeechKind
import mihon.ai.pipeline.ValidationResult
import mihon.core.common.ai.AiBackend
import mihon.core.common.ai.AiModel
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
    val kind: SpeechKind = SpeechKind.FALA,
    val hasClearTail: Boolean = false,
    val order: Int = 0,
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
        return when (val result = DubbingJsonValidator.validate(raw, boxes.map { it.id }.toSet())) {
            is ValidationResult.Valid -> Result.Valid(result.entries.map { it.toSegment() })
            is ValidationResult.Invalid -> Result.Invalid(result.error)
        }
    }
}

internal fun DubbingEntry.toSegment(): SpeechSegment = SpeechSegment(
    ids = ids,
    speaker = when (speaker) {
        PipelineSpeaker.FEMALE -> Speaker.FEMALE
        PipelineSpeaker.MALE -> Speaker.MALE
        PipelineSpeaker.NARRATION -> Speaker.NARRATION
        PipelineSpeaker.IGNORE -> Speaker.IGNORE
    },
    kind = when (kind) {
        PipelineSpeechKind.FALA -> SpeechKind.FALA
        PipelineSpeechKind.PENSAMENTO -> SpeechKind.PENSAMENTO
        PipelineSpeechKind.GRITO -> SpeechKind.GRITO
        PipelineSpeechKind.SUSSURRO -> SpeechKind.SUSSURRO
        PipelineSpeechKind.NARRACAO -> SpeechKind.NARRACAO
    },
    hasClearTail = hasClearTail,
    order = order,
)

internal fun OcrBox.toBubble(): OcrBubble = OcrBubble(
    id = id,
    box = BubbleBox(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()),
    text = text,
)

internal fun ReadingDirection.toPipeline(): PipelineReadingDirection = when (this) {
    ReadingDirection.RIGHT_TO_LEFT -> PipelineReadingDirection.MANGA_RTL
    ReadingDirection.TOP_TO_BOTTOM -> PipelineReadingDirection.WEBTOON_VERTICAL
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
        return OcrTextCleaner.isScanJunk(text) || junkPatterns.any { it.containsMatchIn(text) }
    }
}

/**
 * Ordem heurística de reserva quando o modelo falha nas tentativas:
 * leitura de cima para baixo, da direita para a esquerda dentro da faixa,
 * que é o sentido clássico do mangá, com voz de narração como padrão.
 */
object AiHeuristicOrder {

    fun order(
        boxes: List<OcrBox>,
        direction: ReadingDirection = ReadingDirection.RIGHT_TO_LEFT,
    ): List<SpeechSegment> {
        if (boxes.isEmpty()) return emptyList()
        val entries = ReadingOrderSorter.buildPositionalFallback(
            bubbles = boxes.map { it.toBubble() },
            direction = direction.toPipeline(),
            pageWidth = boxes.maxOf { it.right }.toFloat(),
            pageHeight = boxes.maxOf { it.bottom }.toFloat(),
        )
        return entries.map { it.toSegment() }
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
     * Pede o julgamento ao modelo, valida com o validador puro da
     * pipeline e, em caso de JSON inválido, refaz a requisição mostrando
     * o erro. O falante final passa pela máquina de estados de fallback:
     * balão conectado repete o falante, caixa de borda vira narração e
     * sem rabicho claro alterna no pingue-pongue em vez de chutar.
     * Esgotadas as tentativas, cai para a heurística posicional para a
     * leitura nunca travar.
     */
    suspend fun judge(
        engine: AiVisionEngine,
        pageImagePath: String,
        boxes: List<OcrBox>,
        direction: ReadingDirection = ReadingDirection.RIGHT_TO_LEFT,
    ): List<SpeechSegment> {
        var lastError: String? = null
        repeat(MAX_ATTEMPTS) {
            val raw = runCatching { engine.judgePage(pageImagePath, boxes, lastError) }
                .getOrElse { lastError = it.message; return@repeat }
            when (val result = AiJsonValidator.validate(raw, boxes)) {
                is AiJsonValidator.Result.Valid -> return resolveSpeakers(result.segments, boxes)
                is AiJsonValidator.Result.Invalid -> lastError = result.error
            }
        }
        return AiHeuristicOrder.order(boxes, direction)
    }

    private fun resolveSpeakers(segments: List<SpeechSegment>, boxes: List<OcrBox>): List<SpeechSegment> {
        if (boxes.isEmpty()) return segments
        val byId = boxes.associateBy { it.id }
        val pageWidth = boxes.maxOf { it.right }.toFloat()
        val pageHeight = boxes.maxOf { it.bottom }.toFloat()
        val stateMachine = SpeakerFallbackStateMachine()
        return segments.sortedBy { it.order }.map { segment ->
            val firstBox = segment.ids.firstNotNullOfOrNull { byId[it] } ?: return@map segment
            val decision = stateMachine.resolve(
                box = firstBox.toBubble().box,
                pageWidth = pageWidth,
                pageHeight = pageHeight,
                isRectangular = false,
                predictedSpeaker = when (segment.speaker) {
                    Speaker.FEMALE -> PipelineSpeaker.FEMALE
                    Speaker.MALE -> PipelineSpeaker.MALE
                    Speaker.NARRATION -> PipelineSpeaker.NARRATION
                    Speaker.IGNORE -> PipelineSpeaker.IGNORE
                },
                predictedKind = when (segment.kind) {
                    SpeechKind.FALA -> PipelineSpeechKind.FALA
                    SpeechKind.PENSAMENTO -> PipelineSpeechKind.PENSAMENTO
                    SpeechKind.GRITO -> PipelineSpeechKind.GRITO
                    SpeechKind.SUSSURRO -> PipelineSpeechKind.SUSSURRO
                    SpeechKind.NARRACAO -> PipelineSpeechKind.NARRACAO
                },
                hasClearTail = segment.hasClearTail,
            )
            segment.copy(
                speaker = when (decision.speaker) {
                    PipelineSpeaker.FEMALE -> Speaker.FEMALE
                    PipelineSpeaker.MALE -> Speaker.MALE
                    PipelineSpeaker.NARRATION -> Speaker.NARRATION
                    PipelineSpeaker.IGNORE -> Speaker.IGNORE
                },
            )
        }
    }

    /**
     * Schema plano declarado como lista YAML, que é o formato que o
     * LFM2.5-VL-450M-Extract foi treinado para seguir. A inferência
     * precisa rodar com decodificação greedy, temperatura 0, imagem
     * única e turno único, como manda o model card.
     */
    fun buildPrompt(
        boxes: List<OcrBox>,
        previousError: String?,
        direction: ReadingDirection = ReadingDirection.RIGHT_TO_LEFT,
    ): String {
        return LfmExtractSchema.buildPrompt(
            bubbles = boxes.map { it.toBubble() },
            direction = direction.toPipeline(),
            previousValidationError = previousError,
        )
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
        val byId = boxes.associateBy { it.id }
        return ReadingOrderSorter.sort(
            bubbles = boxes.map { it.toBubble() },
            direction = direction.toPipeline(),
            rowTolerancePx = verticalTolerancePx.toFloat(),
        ).mapNotNull { byId[it.id] }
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

    /** Texto pronto para a voz, ou vazio quando é lixo de scan ou SFX solto. */
    fun clean(raw: String): String = OcrTextCleaner.cleanAndFilter(raw).orEmpty()

    /** Onomatopeia fora de balão não é narrada por padrão. */
    fun isOnomatopoeia(text: String): Boolean = OcrTextCleaner.isStandaloneSfx(text)
}

/**
 * Cache por hash perceptual simples da página e janela dos últimos
 * balões no scroll vertical, para não redublar o que já tocou.
 */
class AiPageCache(private val maxEntries: Int = 32) {

    private val seen = LinkedHashMap<Long, List<SpeechSegment>>()

    fun perceptualHash(grayPixels: IntArray, width: Int, height: Int): Long {
        if (grayPixels.isEmpty() || width < 2 || height < 1) return 0
        return PerceptualHash.computeDHash(grayPixels, width, height)
    }

    fun perceptualHash(grayPixels: IntArray): Long {
        val side = kotlin.math.sqrt(grayPixels.size.toDouble()).toInt()
        if (side >= 2 && side * side == grayPixels.size) {
            return perceptualHash(grayPixels, side, side)
        }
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
