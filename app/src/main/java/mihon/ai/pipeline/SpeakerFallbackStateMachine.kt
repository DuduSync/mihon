package mihon.ai.pipeline

data class SpeakerDecision(
    val speaker: Speaker,
    val kind: SpeechKind,
    val skipVlm: Boolean,
    val reason: String,
)

/**
 * Maquina de estados de fallback para atribuicao de falante entre baloes consecutivos.
 *
 * Regras (CONTEXTO-MIHON-AI.md):
 * 1. Caixa retangular na borda -> narracao.
 * 2. Balao conectado/sobreposto ao anterior -> reutiliza ultimo falante e pula VLM.
 * 3. `IGNORE` nao altera o ultimo falante nem o historico.
 * 4. Sem rabicho claro ou sem predicao -> alterna no pingue-pongue entre os ultimos 2
 *    personagens distintos (FEMALE/MALE), ou repete ultimo falante.
 */
class SpeakerFallbackStateMachine(
    private val connectedTolerancePx: Float = 8f,
    private val edgeMarginRatio: Float = 0.04f,
) {
    private var lastSpeaker: Speaker? = null
    private var lastKind: SpeechKind = SpeechKind.FALA
    private var lastBox: BubbleBox? = null
    private val recentCharacters: ArrayDeque<Speaker> = ArrayDeque()

    fun reset() {
        lastSpeaker = null
        lastKind = SpeechKind.FALA
        lastBox = null
        recentCharacters.clear()
    }

    fun shouldSkipVlm(box: BubbleBox): Boolean {
        val prev = lastBox ?: return false
        val prevSpeaker = lastSpeaker ?: return false
        if (prevSpeaker == Speaker.IGNORE) return false
        return box.overlaps(prev, connectedTolerancePx)
    }

    fun resolve(
        box: BubbleBox,
        pageWidth: Float,
        pageHeight: Float,
        isRectangular: Boolean,
        predictedSpeaker: Speaker?,
        predictedKind: SpeechKind?,
        hasClearTail: Boolean,
    ): SpeakerDecision {
        // Regra 1: VLM marcou explicitamente como ignorar.
        if (predictedSpeaker == Speaker.IGNORE) {
            return SpeakerDecision(
                speaker = Speaker.IGNORE,
                kind = predictedKind ?: SpeechKind.FALA,
                skipVlm = false,
                reason = "vlm_ignore",
            )
        }

        // Regra 2: balao conectado/sobreposto ao anterior -> repete falante.
        val prevBox = lastBox
        val prevSpeaker = lastSpeaker
        if (prevBox != null && prevSpeaker != null && box.overlaps(prevBox, connectedTolerancePx)) {
            lastBox = box
            val effectiveKind = predictedKind ?: lastKind
            lastKind = effectiveKind
            return SpeakerDecision(
                speaker = prevSpeaker,
                kind = effectiveKind,
                skipVlm = true,
                reason = "connected_bubble",
            )
        }

        // Regra 3: caixa quadrada encostada na borda sem rabicho claro -> narracao.
        if (isRectangular && box.isNearEdge(pageWidth, pageHeight, edgeMarginRatio) && !hasClearTail) {
            record(Speaker.NARRATION, SpeechKind.NARRACAO, box)
            return SpeakerDecision(
                speaker = Speaker.NARRATION,
                kind = SpeechKind.NARRACAO,
                skipVlm = false,
                reason = "edge_rectangular_narration",
            )
        }

        // Regra 4: predicao confiavel com rabicho claro (ou narracao explicita).
        if (predictedSpeaker != null && (hasClearTail || predictedSpeaker == Speaker.NARRATION)) {
            val effectiveKind = if (predictedSpeaker == Speaker.NARRATION) {
                SpeechKind.NARRACAO
            } else {
                predictedKind ?: SpeechKind.FALA
            }
            record(predictedSpeaker, effectiveKind, box)
            return SpeakerDecision(
                speaker = predictedSpeaker,
                kind = effectiveKind,
                skipVlm = false,
                reason = "vlm_clear_tail",
            )
        }

        // Regra 5: sem rabicho claro -> alterna pingue-pongue se houver 2 personagens recentes.
        val fallbackSpeaker = when {
            recentCharacters.size >= 2 && lastSpeaker != null && lastSpeaker != Speaker.NARRATION -> {
                recentCharacters.firstOrNull { it != lastSpeaker } ?: lastSpeaker!!
            }
            predictedSpeaker != null -> predictedSpeaker
            lastSpeaker != null -> lastSpeaker!!
            else -> Speaker.NARRATION
        }
        val effectiveKind = if (fallbackSpeaker == Speaker.NARRATION) {
            SpeechKind.NARRACAO
        } else {
            predictedKind ?: SpeechKind.FALA
        }
        record(fallbackSpeaker, effectiveKind, box)
        return SpeakerDecision(
            speaker = fallbackSpeaker,
            kind = effectiveKind,
            skipVlm = false,
            reason = "fallback_state_machine",
        )
    }

    private fun record(speaker: Speaker, kind: SpeechKind, box: BubbleBox) {
        lastSpeaker = speaker
        lastKind = kind
        lastBox = box
        if (speaker == Speaker.FEMALE || speaker == Speaker.MALE) {
            recentCharacters.remove(speaker)
            recentCharacters.addLast(speaker)
            while (recentCharacters.size > 2) {
                recentCharacters.removeFirst()
            }
        }
    }
}
