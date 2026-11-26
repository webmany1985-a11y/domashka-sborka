package by.semya.domashka.core

import kotlinx.serialization.Serializable

// Общие типы всех зон (задал архитектор). Менять — через координатора.

/**
 * Язык учебника. Задаётся НА КАЖДОЕ ЗАНЯТИЕ (учебники и русские, и
 * белорусские): модель определяет его по фото (PageContent.language),
 * ребёнок/родитель может поправить переключателем на экране чтения.
 * С ним запускаются распознавание речи, синтез и все запросы к модели.
 *
 * Входит в формат файла истории — константы не переименовывать.
 */
@Serializable
enum class Language(val tag: String, val title: String) {
    RU("ru-RU", "Русский"),
    BE("be-BY", "Беларуская");

    companion object {
        fun from(value: String?): Language = entries.firstOrNull { it.name == value } ?: RU
    }
}

/**
 * Есть ли на телефоне голос (TextToSpeech) или распознавание (SpeechRecognizer)
 * для языка. UNKNOWN — телефон не ответил (служба не умеет проверять, Android
 * до 13 без ответа на запрос языков); экран тогда пробует как SUPPORTED.
 */
enum class LanguageSupport { SUPPORTED, NOT_SUPPORTED, UNKNOWN }
