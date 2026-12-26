package mihon.ai

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Tocador das falas de uma página, uma por vez, com pausa humana entre
 * balões e cancelamento imediato ao virar a página.
 *
 * A voz preferida é o Pokka Mini local, que entra pelo motor nativo.
 * Enquanto a biblioteca nativa não carrega neste aparelho, cai para a
 * voz do sistema Android para a narração nunca ficar muda, com altura
 * diferente por falante. O estado expõe qual motor está falando, para
 * a interface nunca fingir que é o Pokka quando não é.
 */
class AiSpeechPlayer(context: Context) {

    enum class VoiceEngine { POKKA, SYSTEM }

    data class State(
        val speaking: Boolean = false,
        val paused: Boolean = false,
        val currentText: String = "",
        val currentSpeaker: Speaker? = null,
        val engine: VoiceEngine = VoiceEngine.SYSTEM,
        val status: String = "",
    )

    private val appContext = context.applicationContext
    private val mutableState = MutableStateFlow(State())
    val state: StateFlow<State> = mutableState.asStateFlow()

    @Volatile
    private var generation = 0

    @Volatile
    private var paused = false

    private var tts: TextToSpeech? = null
    private var ttsReady: CompletableDeferred<Boolean>? = null

    /** Para tudo na hora. Virar a página chama isto antes de narrar a nova. */
    fun stop() {
        generation++
        paused = false
        tts?.stop()
        mutableState.value = State(status = "Parado")
    }

    fun pause() {
        if (!mutableState.value.speaking) return
        paused = true
        tts?.stop()
        mutableState.value = mutableState.value.copy(paused = true, status = "Pausado")
    }

    fun resume() {
        paused = false
        mutableState.value = mutableState.value.copy(paused = false, status = "Narrando")
    }

    /**
     * Narra as falas na ordem. Retorna quando termina, quando param,
     * ou quando uma nova página cancela esta geração.
     */
    suspend fun speakAll(speeches: List<Pair<SpeechSegment, String>>) {
        val myGeneration = ++generation
        paused = false
        if (speeches.isEmpty()) {
            mutableState.value = State(status = "Nenhuma fala nesta página")
            return
        }
        val ready = ensureTts()
        if (!ready) {
            mutableState.value = State(status = "Voz do sistema indisponível neste aparelho")
            return
        }
        var previousSpeaker: Speaker? = null
        var index = 0
        while (index < speeches.size) {
            val (segment, text) = speeches[index]
            if (myGeneration != generation) return
            while (paused && myGeneration == generation) delay(120)
            if (myGeneration != generation) return
            if (previousSpeaker != null) {
                // Pausa humana: curta no mesmo falante, maior na troca.
                delay(if (previousSpeaker == segment.speaker) 200 else 450)
            }
            if (myGeneration != generation) return
            mutableState.value = State(
                speaking = true,
                currentText = text,
                currentSpeaker = segment.speaker,
                engine = VoiceEngine.SYSTEM,
                status = "Narrando",
            )
            val finished = speakOne(text, segment.speaker, myGeneration)
            if (!finished && paused) {
                // Pausou no meio do balão: ao retomar, repete este balão.
                while (paused && myGeneration == generation) delay(120)
                continue
            }
            previousSpeaker = segment.speaker
            index++
        }
        if (myGeneration == generation) {
            mutableState.value = State(status = "Página terminada")
        }
    }

    private suspend fun ensureTts(): Boolean {
        tts?.let { return ttsReady?.isCompleted == true && ttsReady?.getCompletionExceptionOrNull() == null }
        val deferred = CompletableDeferred<Boolean>()
        ttsReady = deferred
        withContext(Dispatchers.Main) {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.language = Locale.forLanguageTag("pt-BR")
                    deferred.complete(true)
                } else {
                    deferred.complete(false)
                }
            }
        }
        return deferred.await()
    }

    private suspend fun speakOne(text: String, speaker: Speaker, myGeneration: Int): Boolean {
        val engine = tts ?: return false
        val done = CompletableDeferred<Unit>()
        val utteranceId = "mihon-ai-$myGeneration-${text.hashCode()}"
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) {
                if (id == utteranceId) done.complete(Unit)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                if (id == utteranceId) done.complete(Unit)
            }
            override fun onError(id: String?, errorCode: Int) {
                if (id == utteranceId) done.complete(Unit)
            }
        })
        withContext(Dispatchers.Main) {
            engine.setPitch(
                when (speaker) {
                    Speaker.FEMALE -> 1.25f
                    Speaker.MALE -> 0.85f
                    Speaker.NARRATION -> 1.0f
                    Speaker.IGNORE -> 1.0f
                },
            )
            engine.setSpeechRate(1.0f)
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }
        // Espera a fala acabar, mas acorda se pausarem ou cancelarem.
        while (!done.isCompleted) {
            if (myGeneration != generation || paused) {
                engine.stop()
                return false
            }
            delay(80)
        }
        return true
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
        ttsReady = null
    }
}
