package by.semya.domashka.core.speech

/**
 * Решения о голосе синтеза без Android (подход JARVIS `VoicePlan`): какие
 * голоса показывать и что сказать, если выбранный голос не применился.
 */
object VoicePlan {

    /** Голос движка в виде, в котором его отдаёт `TextToSpeech.getVoices()`. */
    data class EngineVoice(
        val name: String,
        /** Код языка без региона: «ru», «be». */
        val language: String,
        val networkRequired: Boolean,
        val features: Set<String> = emptySet(),
        val quality: Int = 0,
    )

    /** Голос в списке выбора. */
    data class Choice(val id: String, val title: String, val needsNetwork: Boolean)

    /** `TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED`. */
    const val FEATURE_NOT_INSTALLED = "notInstalled"

    /** У Google TTS `ru-RU-language` — другое имя голоса по умолчанию, то есть повтор одного из остальных. */
    private const val ALIAS_SUFFIX = "-language"

    /**
     * Голоса, которые можно выбрать для языка [languageCode]: без дубликатов
     * (по имени), без «не установленных» (движок их только ставит на
     * скачивание, а говорит другим голосом) и без повтора голоса по
     * умолчанию. Локальные раньше сетевых; внутри — по имени.
     */
    fun selectable(voices: Collection<EngineVoice>, languageCode: String): List<EngineVoice> {
        val usable = voices.asSequence()
            .filter { it.language.equals(languageCode, ignoreCase = true) }
            .filterNot { FEATURE_NOT_INSTALLED in it.features }
            .distinctBy { it.name }
            .sortedWith(compareBy({ it.networkRequired }, { it.name }))
            .toList()
        val real = usable.filterNot { it.name.endsWith(ALIAS_SUFFIX) }
        return real.ifEmpty { usable }
    }

    /** Названия для людей: «Голос 1», «Голос 2, нужен интернет». Имена движка («ru-ru-x-ruf-local») служебные. */
    fun choices(voices: Collection<EngineVoice>, languageCode: String): List<Choice> =
        selectable(voices, languageCode).mapIndexed { index, v ->
            Choice(
                id = v.name,
                title = "Голос ${index + 1}" + if (v.networkRequired) ", нужен интернет" else "",
                needsNetwork = v.networkRequired,
            )
        }

    /** Что движку передать: выбранный голос из [available] или голос по умолчанию. */
    sealed interface Resolution {
        /** Применить голос [name]. */
        data class Use(val name: String) : Resolution

        /** Голос по умолчанию; [problem] — почему, для экрана (null — голос не выбирали). */
        data class Default(val problem: String?) : Resolution
    }

    /**
     * @param selected Settings.voiceRu/voiceBe; null/пусто — голос по умолчанию.
     * @param engineVoices все голоса движка (чтобы отличить «удалён» от «не установлен»).
     */
    fun resolve(selected: String?, engineVoices: Collection<EngineVoice>, languageCode: String): Resolution {
        if (selected.isNullOrBlank()) return Resolution.Default(null)
        val voice = engineVoices.firstOrNull { it.name == selected }
            ?: return Resolution.Default(MISSING)
        if (!voice.language.equals(languageCode, ignoreCase = true)) return Resolution.Default(OTHER_LANGUAGE)
        if (FEATURE_NOT_INSTALLED in voice.features) return Resolution.Default(NOT_INSTALLED)
        return Resolution.Use(voice.name)
    }

    /**
     * Итог `setVoice`: null — голос применён; иначе текст для экрана.
     * @param result код возврата `setVoice` (0 — успех).
     * @param actual имя голоса, которым движок будет говорить (`getVoice()`).
     */
    fun verify(requested: String, result: Int, actual: String?, actualNotInstalled: Boolean): String? = when {
        result != 0 -> REFUSED
        actual != null && actual != requested -> REFUSED
        actualNotInstalled -> NOT_INSTALLED
        else -> null
    }

    const val MISSING = "Выбранный голос больше не доступен на телефоне (удалён или обновился движок речи) — звучит голос по умолчанию."
    const val OTHER_LANGUAGE = "Выбранный голос относится к другому языку — звучит голос по умолчанию."
    const val NOT_INSTALLED = "Данные выбранного голоса не скачаны — звучит голос по умолчанию."
    const val REFUSED = "Движок речи не принял выбранный голос — звучит голос по умолчанию."
    const val NO_NETWORK = "Выбранный голос требует интернета, а сети нет — звучит голос по умолчанию."

    fun rate(value: Float): Float = if (value.isNaN()) 1f else value.coerceIn(0.5f, 2.0f)
    fun pitch(value: Float): Float = if (value.isNaN()) 1f else value.coerceIn(0.5f, 2.0f)
}
