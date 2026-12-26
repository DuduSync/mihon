package mihon.core.common.ai

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum

@Inject
@SingleIn(AppScope::class)
class AiReadingPreferences(
    preferenceStore: PreferenceStore,
) {

    val enabled: Preference<Boolean> = preferenceStore.getBoolean("ai_reading_enabled", false)

    val model: Preference<AiModel> = preferenceStore.getEnum(
        "ai_reading_model",
        AiModel.LFM_450M,
    )

    val backend: Preference<AiBackend> = preferenceStore.getEnum(
        "ai_reading_backend",
        AiBackend.AUTO,
    )

    val femaleVoice: Preference<String> = preferenceStore.getString(
        "ai_reading_female_voice",
        "en-us-f2",
    )

    val maleVoice: Preference<String> = preferenceStore.getString(
        "ai_reading_male_voice",
        "pt",
    )

    val readNarration: Preference<Boolean> = preferenceStore.getBoolean(
        "ai_reading_read_narration",
        true,
    )

    val readOnomatopoeia: Preference<Boolean> = preferenceStore.getBoolean(
        "ai_reading_read_onomatopoeia",
        false,
    )

    val readingDirection: Preference<AiReadingDirection> = preferenceStore.getEnum(
        "ai_reading_direction",
        AiReadingDirection.RIGHT_TO_LEFT,
    )

    val debugVisual: Preference<Boolean> = preferenceStore.getBoolean(
        "ai_reading_debug_visual",
        false,
    )

    val precisePerBalloon: Preference<Boolean> = preferenceStore.getBoolean(
        "ai_reading_precise_per_balloon",
        false,
    )

    val benchmarkResult: Preference<String> = preferenceStore.getString(
        "ai_reading_benchmark_result",
        "",
    )
}

enum class AiModel {
    LFM_450M,
    SMOL_256M,
}

enum class AiReadingDirection {
    RIGHT_TO_LEFT,
    TOP_TO_BOTTOM,
}

enum class AiBackend {
    AUTO,
    NPU,
    GPU,
    CPU,
}
