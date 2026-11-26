package by.semya.domashka

import kotlinx.coroutines.launch
import android.content.Context
import android.os.Build
import by.semya.domashka.cloud.HttpTransport
import by.semya.domashka.core.ai.CloudHomeworkAssistant
import by.semya.domashka.core.ai.CloudDiaryParser
import by.semya.domashka.core.ai.CloudHomeworkChecker
import by.semya.domashka.core.diary.DiaryParser
import by.semya.domashka.core.diary.DiaryStore
import by.semya.domashka.core.pupil.FilePupilStore
import by.semya.domashka.core.pupil.PupilDataStores
import by.semya.domashka.core.pupil.PupilSecrets
import by.semya.domashka.core.pupil.PupilStore
import by.semya.domashka.core.pupil.SelectedPupilDiaryStore
import by.semya.domashka.core.pupil.SelectedPupilHistoryStore
import by.semya.domashka.core.homework.HomeworkChecker
import by.semya.domashka.core.ai.HomeworkAssistant
import by.semya.domashka.core.ai.CloudModelProbe
import by.semya.domashka.core.ai.ModelProbe
import by.semya.domashka.core.history.HistoryStore
import by.semya.domashka.speech.AndroidSpeechInput
import by.semya.domashka.speech.AndroidSpeechOutput
import by.semya.domashka.speech.SpeechInput
import by.semya.domashka.speech.SpeechOutput
import by.semya.domashka.storage.BookLibrary
import by.semya.domashka.storage.BookShelfOverLibrary
import by.semya.domashka.storage.PdfPageRenderer
import by.semya.domashka.ui.viewmodel.PdfPagesOpener
import by.semya.domashka.storage.FileBookLibrary
import by.semya.domashka.storage.JournalStore
import by.semya.domashka.storage.JournalUploader
import by.semya.domashka.storage.PhotoFiles
import by.semya.domashka.storage.SecureStore
import by.semya.domashka.storage.SettingsStore
import by.semya.domashka.storage.AndroidSystemDownloads
import by.semya.domashka.storage.TextbookDownloader
import by.semya.domashka.storage.TextbookPortal
import by.semya.domashka.ui.viewmodel.BookShelf
import by.semya.domashka.ui.viewmodel.TextbookDownloads
import by.semya.domashka.ui.viewmodel.TextbookSource
import by.semya.domashka.ui.viewmodel.JournalUpload
import java.io.File

/**
 * Все зависимости приложения в одном месте. Hilt не нужен: объектов десяток,
 * граф плоский. Всё создаётся лениво — запуск не ждёт Keystore и TTS.
 *
 * ViewModel получает отсюда интерфейсы (HomeworkAssistant, HistoryStore,
 * SpeechInput/Output, SettingsStore) — о сети, файлах и Android API не знает.
 * В тестах ViewModel подставляются поддельные реализации тех же интерфейсов.
 */
class AppContainer(context: Context) {
    private val app = context.applicationContext

    val secureStore: SecureStore by lazy { SecureStore.get(app) }

    val settingsStore: SettingsStore by lazy { SettingsStore(app, secureStore) }

    /**
     * Ученики (files/pupils.json). Первый запуск после обновления создаёт ученика из прежнего имени
     * ребёнка в настройках; его дневник и история — прежние diary.json и history.json.
     */
    val pupilStore: PupilStore by lazy {
        FilePupilStore(File(app.filesDir, PUPILS_FILE), legacyName = { settingsStore.settings.value.childName })
    }

    /** Пароль и токен schools.by на ученика — в шифрованном хранилище. */
    val pupilSecrets: PupilSecrets get() = secureStore

    /** Активная сеть телефона идёт через VPN (для понятного текста, когда schools.by не отвечает). */
    fun vpnActive(): Boolean {
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)
    }

    /** Дневник и история на ученика; одно хранилище на файл за процесс. Синхронизация — только через него с явным id. */
    val pupilData: PupilDataStores by lazy { PupilDataStores(app.filesDir) }

    /** «Обновить из schools.by»: прямой обмен с diary.e-schools.by по логину и паролю ученика; запись в дневник ученика с явным id. */
    private val lowEnd: Boolean by lazy { by.semya.domashka.ui.visual.isLowEnd(app) }
    private val sectionsScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    /** Разделы e-schools сверх дневника: итоговые, предметы, доп. образование, питание, задолженность. */
    val eschoolsSections by lazy {
        by.semya.domashka.core.eschools.EschoolsSectionsCollector(
            by.semya.domashka.core.eschools.EschoolsProbe(by.semya.domashka.cloud.EschoolsHttpTransport(::vpnActive)), pupilData,
        )
    }

    val schoolsSync: by.semya.domashka.core.eschools.SchoolsSync by lazy {
        by.semya.domashka.core.eschools.EschoolsSchoolsSync(
            pupilStore, pupilSecrets, pupilData,
            by.semya.domashka.core.eschools.HttpEschoolsClient(by.semya.domashka.cloud.EschoolsHttpTransport(::vpnActive)),
            journal,
            // Разделы — в фоне: обновление дневника их не ждёт (сборка 45)
            // На слабом телефоне (бюджетный телефон ученика, 2 ГБ) — не сами: код сайта e-schools — мегабайты; там разделы —
            // кнопкой «Обновить из e-schools» в разделе (сборка 47)
            sections = { id, token, ids ->
                if (!lowEnd) sectionsScope.launch { runCatching { eschoolsSections.collect(id, token, ids) } }
            },
        )
    }

    /**
     * Обновление при открытии приложения: дневник (текущая и следующая неделя) и учебники по предметам
     * дневника (по любой сети). Без фоновой работы — указание пользователя 22.10.2026.
     */
    val autoSync: by.semya.domashka.auto.AutoSyncRunner by lazy {
        by.semya.domashka.auto.AutoSyncRunner(
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
            make = { notifier ->
                by.semya.domashka.auto.AutoSync(
                    pupils = pupilStore, secrets = pupilSecrets, diaryOf = { id -> pupilData.diary(id) }, sync = schoolsSync,
                    catalog = textbookSource, downloads = textbookDownloads, shelf = bookShelf, notifier = notifier,
                    prefs = by.semya.domashka.auto.SharedAutoSyncPrefs(app), journal = journal,
                )
            },
        )
    }

    /** История выбранного ученика. */
    val historyStore: HistoryStore by lazy { SelectedPupilHistoryStore({ pupilStore.selected.value.id }, pupilData) }

    /** Транспорт помощника: Qwen-сайт для разговорных операций, сеть — для распознавания фото. */
    val aiTransport: by.semya.domashka.core.ai.AiTransport by lazy {
        by.semya.domashka.qwen.QwenWeb.want = {
            val st = settingsStore.settings.value
            org.json.JSONObject().apply {
                if (st.qwenModel.isNotBlank()) put("model", st.qwenModel)
                // По умолчанию — «Быстрый»: «Авто» думает ~20 с даже над «Как дела» (журнал 29.10.2026)
                put("thinking", st.qwenThinking.ifBlank { "Быстрый" })
                st.qwenSearch?.let { put("search", it) }
            }
        }
        by.semya.domashka.qwen.QwenWeb.log = { line ->
            runCatching {
                journal.record(
                    by.semya.domashka.core.journal.JournalEntry(
                        id = java.util.UUID.randomUUID().toString(), at = System.currentTimeMillis(),
                        kind = by.semya.domashka.core.journal.JournalKind.LESSON_EVENT, operation = "Помощник", response = line,
                    ),
                )
            }
        }
        by.semya.domashka.qwen.DeepSeekWeb.want = {
            val st = settingsStore.settings.value
            org.json.JSONObject().put("thinking", st.deepseekThink).put("search", st.deepseekSearch)
        }
        by.semya.domashka.qwen.QwenTransport(app, HttpTransport()) {
            settingsStore.settings.value.let { it.chatMain to it.chatFallback }
        }
    }

    /** Сохранённые «Ответы» для родителя (сборка 66): по заданию, 14 дней, только на этом телефоне. */
    val answerCache: by.semya.domashka.core.ai.AnswerCache by lazy {
        by.semya.domashka.core.ai.FileAnswerCache(File(app.filesDir, "answers.json"))
    }

    val assistant: HomeworkAssistant by lazy {
        CloudHomeworkAssistant(aiTransport, journal = journal) { task -> settingsStore.aiConfig(task) }
    }

    /** Режим «Домашнее задание»: найти задание, проверить устный ответ и тетрадь. */
    val homeworkChecker: HomeworkChecker by lazy {
        CloudHomeworkChecker(aiTransport, journal = journal) { task -> settingsStore.aiConfig(task) }
    }

    /** «Проверить» из дневника: фото тетради → три оценки и разбор (сборка 74). */
    val notebookReviewer: by.semya.domashka.core.ai.NotebookReviewer by lazy {
        by.semya.domashka.core.ai.NotebookReviewer(aiTransport, journal = journal) { task -> settingsStore.aiConfig(task) }
    }

    /** «Стихотворение наизусть»: текст стихотворения со страницы учебника (сборка 75). */
    val poemTextFinder: by.semya.domashka.core.ai.PoemTextFinder by lazy {
        by.semya.domashka.core.ai.PoemTextFinder(aiTransport, journal = journal) { task -> settingsStore.aiConfig(task) }
    }

    /** Непроверенные фото тетради — files/tetrad, до успешной проверки. */
    val notebookPhotos: by.semya.domashka.ui.viewmodel.NotebookPhotoStore by lazy {
        by.semya.domashka.storage.FileNotebookPhotoStore(File(app.filesDir, by.semya.domashka.storage.FileNotebookPhotoStore.DIR))
    }

    /** Дневник домашних заданий (files/diary.json). Имя свойства использует DiaryContentProvider. */
    val activeTask = by.semya.domashka.ui.viewmodel.ActiveTask()
    val diaryStore: DiaryStore by lazy { SelectedPupilDiaryStore({ pupilStore.selected.value.id }, pupilData) }

    /** Разбор дневника моделью: фото, речь, текст страницы электронного дневника. */
    val diaryParser: DiaryParser by lazy {
        CloudDiaryParser(aiTransport, journal = journal) { task -> settingsStore.aiConfig(task) }
    }

    /** «Проверить» в настройках: ключ, модель, текст, фото, инструменты. */
    val modelProbe: ModelProbe by lazy {
        CloudModelProbe(HttpTransport(), journal)
    }

    /** Перечень всех моделей OpenRouter для выбора в настройках; копия на диске — files/modeli-openrouter.json. */
    val modelCatalog: by.semya.domashka.core.ai.ModelCatalogSource by lazy {
        by.semya.domashka.core.ai.OpenRouterModelCatalog(HttpTransport(), File(app.filesDir, "modeli-openrouter.json"))
    }

    /** «Мои книги»: файлы и разобранные главы в files/books/. */
    val bookLibrary: BookLibrary by lazy { FileBookLibrary(app) }

    /** Узкий вид библиотеки для экранов (ui.viewmodel.BookShelf). */
    val bookShelf: BookShelf by lazy { BookShelfOverLibrary(bookLibrary) }

    /** Страницы PDF для просмотра книги (storage/PdfPageRenderer). */
    val pdfPagesOpener: PdfPagesOpener = PdfPagesOpener { file -> PdfPageRenderer.open(file) }

    /** Учебники с портала e-padruchnik.adu.by: поиск и скачивание в «Мои книги»; записи — в журнал. */
    val textbookSource: TextbookSource by lazy {
        TextbookPortal(bookLibrary, app.cacheDir, journal = journal)
    }

    /**
     * Загрузки учебников системным DownloadManager (докачка, без предела размера). Один экземпляр
     * на процесс: состояние и опрос общие для всех экранов.
     */
    val textbookDownloads: TextbookDownloads by lazy {
        TextbookDownloader(
            library = bookLibrary,
            system = AndroidSystemDownloads(app),
            prefs = TextbookDownloader.prefs(app),
            fallback = textbookSource,
            journal = journal,
        )
    }

    /**
     * Журнал: JournalSink для записи и всё для экрана журнала. Ключ и токен
     * из хранилища вырезаются из записей буквально.
     */
    val journal: JournalStore by lazy {
        JournalStore(
            file = File(app.filesDir, JOURNAL_FILE),
            exportDir = File(app.cacheDir, "zhurnal"),
            header = ::journalHeader,
            secrets = {
                listOfNotNull(secureStore.apiKey, secureStore.githubToken, secureStore.mestoToken, secureStore.qwenPassword, secureStore.deepseekPassword) +
                    runCatching { secureStore.allSecrets(pupilStore.pupils.value.map { it.id }) }.getOrDefault(emptyList())
            },
        )
    }

    /** «Выгрузить в репозиторий» (ветка zhurnaly), токен — тот же, что для обновлений. */
    val journalUploader: JournalUploader by lazy { JournalUploader(journal, token = { secureStore.githubToken }) }

    val journalUpload: JournalUpload get() = journalUploader

    val speechInput: SpeechInput by lazy { AndroidSpeechInput(app) }

    val speechOutput: SpeechOutput by lazy { AndroidSpeechOutput(app) { settingsStore.settings.value } }

    val photoFiles: PhotoFiles by lazy { PhotoFiles(app) }

    /** Фото страницы задания переживает перезапуск процесса (files/zadanie). */
    val pageStash: by.semya.domashka.ui.viewmodel.PageStash by lazy {
        by.semya.domashka.ui.viewmodel.FilePageStash(File(app.filesDir, "zadanie"))
    }

    private fun journalHeader(): String =
        "Домашка ${BuildConfig.VERSION_NAME} (сборка ${BuildConfig.VERSION_CODE}), Android ${Build.VERSION.RELEASE} " +
            "(API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}"

    companion object {
        /** files/history.json — формат в core/history/HistoryCodec.kt. */
        const val HISTORY_FILE = "history.json"

        /** files/diary.json — формат в core/diary/FileDiaryStore.kt. */
        const val DIARY_FILE = "diary.json"

        /** files/pupils.json — формат в core/pupil/FilePupilStore.kt. */
        const val PUPILS_FILE = "pupils.json"

        /** files/journal.json — формат в core/journal/JournalCodec.kt. */
        const val JOURNAL_FILE = "journal.json"
    }
}
