package eu.kanade.presentation.more.settings.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import eu.kanade.presentation.more.settings.Preference
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import mihon.ai.AiBenchmark
import mihon.ai.AiModelCatalog
import mihon.ai.AiModelDownloader
import mihon.app.di.appGraph
import mihon.core.common.ai.AiBackend
import mihon.core.common.ai.AiModel
import mihon.core.common.ai.AiReadingDirection
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.util.collectAsState

@Serializable
data object SettingsAiReadingScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.pref_category_ai_reading

    @Composable
    override fun getPreferences(): List<Preference> {
        val context = LocalContext.current
        val prefs = remember { context.appGraph.aiReadingPreferences }
        val scope = rememberCoroutineScope()

        val enabled by prefs.enabled.collectAsState()
        val model by prefs.model.collectAsState()
        val benchmarkResult by prefs.benchmarkResult.collectAsState()

        var downloadState by remember { mutableStateOf<String?>(null) }
        var downloadedTick by remember { mutableStateOf(0) }
        var benchmarkRunning by remember { mutableStateOf(false) }

        val modelInfo = AiModelCatalog.info(model)
        val isDownloaded = remember(model, downloadedTick) {
            AiModelCatalog.isDownloaded(context, model)
        }
        val downloadedMb = remember(model, downloadedTick) {
            AiModelCatalog.downloadedSizeMb(context, model)
        }

        return listOf(
            Preference.PreferenceGroup(
                title = "Leitura automática por IA",
                preferenceItems = listOf(
                    Preference.PreferenceItem.SwitchPreference(
                        preference = prefs.enabled,
                        title = "Ativar leitura automática",
                        subtitle = "Acessibilidade: a página visível é lida em voz alta, " +
                            "tudo offline no aparelho",
                    ),
                    Preference.PreferenceItem.InfoPreference(
                        "A IA olha uma captura da página que está na tela, o OCR lê o texto, " +
                            "o modelo decide ordem e voz de cada balão em JSON validado, " +
                            "e a voz narra. Se rolar a página, a leitura troca junto.",
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = "Modelo de visão",
                preferenceItems = listOf(
                    Preference.PreferenceItem.ListPreference(
                        preference = prefs.model,
                        entries = mapOf(
                            AiModel.LFM_450M to "LFM2.5-VL-450M-Extract, equilibrado, JSON estruturado, cerca de 400 MB",
                            AiModel.SMOL_256M to "SmolVLM2-256M, leve, cerca de 279 MB",
                        ),
                        title = "Modelo para baixar",
                        visible = enabled,
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = if (isDownloaded) {
                            "${modelInfo.displayName} baixado, $downloadedMb MB no aparelho"
                        } else {
                            "Baixar ${modelInfo.displayName}, cerca de ${modelInfo.totalSizeMb} MB"
                        },
                        subtitle = downloadState ?: modelInfo.description,
                        visible = enabled,
                        onClick = {
                            if (!isDownloaded && downloadState == null) {
                                downloadState = "Baixando, 0%"
                                scope.launch {
                                    val result = AiModelDownloader.download(context, model) { percent ->
                                        downloadState = "Baixando, $percent%"
                                    }
                                    downloadState = result.fold(
                                        onSuccess = { "Download concluído" },
                                        onFailure = { "Falhou: ${it.message}" },
                                    )
                                    downloadedTick++
                                }
                            }
                        },
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = "Onde o modelo roda",
                preferenceItems = listOf(
                    Preference.PreferenceItem.ListPreference(
                        preference = prefs.backend,
                        entries = mapOf(
                            AiBackend.AUTO to "Automático, NPU depois GPU depois CPU",
                            AiBackend.NPU to "NPU",
                            AiBackend.GPU to "GPU",
                            AiBackend.CPU to "CPU",
                        ),
                        title = "Backend",
                        subtitle = "%s, com fallback automático se falhar",
                        visible = enabled,
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = if (benchmarkRunning) "Benchmark rodando" else "Benchmark",
                        subtitle = benchmarkResult.ifEmpty {
                            "Testa CPU, GPU e NPU neste aparelho e mostra onde fica mais rápido"
                        },
                        visible = enabled,
                        onClick = {
                            if (!benchmarkRunning) {
                                benchmarkRunning = true
                                scope.launch {
                                    val cpu = AiBenchmark.runCpu()
                                    val gpu = AiBenchmark.unavailable(
                                        AiBackend.GPU,
                                        AiBenchmark.detectGpu(context),
                                    )
                                    val npu = AiBenchmark.unavailable(
                                        AiBackend.NPU,
                                        AiBenchmark.detectNpu(),
                                    )
                                    val text = listOf(cpu, gpu, npu).joinToString("\n") {
                                        "${it.backend}: ${it.note}"
                                    } + "\nVencedor nesta build: CPU, aplicado no modo Automático"
                                    prefs.benchmarkResult.set(text)
                                    benchmarkRunning = false
                                }
                            }
                        },
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = "Vozes",
                preferenceItems = listOf(
                    Preference.PreferenceItem.ListPreference(
                        preference = prefs.femaleVoice,
                        entries = mapOf(
                            "en-us-f2" to "Pokka Mini en-us-f2 falando pt-BR",
                            "pt" to "Pokka pt original",
                        ),
                        title = "Voz feminina",
                        visible = enabled,
                    ),
                    Preference.PreferenceItem.ListPreference(
                        preference = prefs.maleVoice,
                        entries = mapOf(
                            "pt" to "Pokka pt original",
                            "en-us-f2" to "Pokka Mini en-us-f2 falando pt-BR",
                        ),
                        title = "Voz masculina",
                        visible = enabled,
                    ),
                    Preference.PreferenceItem.ListPreference(
                        preference = prefs.readingDirection,
                        entries = mapOf(
                            AiReadingDirection.RIGHT_TO_LEFT to "Mangá japonês, direita para esquerda",
                            AiReadingDirection.TOP_TO_BOTTOM to "Webtoon, cima para baixo",
                        ),
                        title = "Sentido de leitura",
                        visible = enabled,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = prefs.precisePerBalloon,
                        title = "Modo preciso por balão",
                        subtitle = "Recorte individual de cada balão, mais lento e mais preciso",
                        visible = enabled,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = prefs.debugVisual,
                        title = "Debug visual",
                        subtitle = "Salva print anotada, recortes, OCR e JSON de cada página",
                        visible = enabled,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = prefs.readNarration,
                        title = "Ler narração",
                        visible = enabled,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        preference = prefs.readOnomatopoeia,
                        title = "Ler onomatopeia",
                        visible = enabled,
                    ),
                    Preference.PreferenceItem.InfoPreference(
                        "Nesta build o motor nativo de visão e a voz Pokka ainda não entraram " +
                            "no APK. Configuração, download do modelo, Benchmark de CPU, " +
                            "validador de JSON e pipeline já estão no código. " +
                            "O botão de narrar no leitor entra junto com o motor nativo.",
                    ),
                ),
            ),
        )
    }
}
