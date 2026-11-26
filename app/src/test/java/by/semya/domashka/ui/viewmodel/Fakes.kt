package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.Language
import by.semya.domashka.core.LanguageSupport
import by.semya.domashka.core.ai.AnswerVerdict
import by.semya.domashka.core.ai.ChatTurn
import by.semya.domashka.core.ai.HomeworkAssistant
import by.semya.domashka.core.ai.PageContent
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.ai.TaskContext
import by.semya.domashka.core.history.HistoryStore
import by.semya.domashka.core.lesson.LessonRecord
import by.semya.domashka.core.reading.ReadingResult
import by.semya.domashka.core.reading.WordMark
import by.semya.domashka.core.reading.WordStatus
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.speech.SpeechEvent
import by.semya.domashka.speech.SpeechInput
import by.semya.domashka.speech.SpeechOutput
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** Главный поток для viewModelScope; корутины выполняются сразу, время — виртуальное. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(val dispatcher: TestDispatcher = UnconfinedTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

class FakeAssistant : HomeworkAssistant {
    var page: () -> PageContent = { PageContent("Жили-были дед да баба.", listOf("Кто жил в избушке?"), Language.RU) }
    var feedback: () -> String = { "Хорошо читаешь!" }
    var questions: () -> List<String> = { listOf("Вопрос один?", "Вопрос два?", "Вопрос три?") }
    /** Вердикты по очереди; кончились — «верно». */
    val verdicts = ArrayDeque<AnswerVerdict>()
    /** Если задано — checkAnswer бросает его (сеть упала). */
    var failCheck: Exception? = null
    var chatReply: () -> String = { "Давай подумаем вместе." }

    val recognizeCalls = mutableListOf<PageImage>()
    val makeQuestionsCalls = mutableListOf<Triple<String, Language, Int>>()
    val hintsGivenSeen = mutableListOf<Int>()
    val answersSeen = mutableListOf<String>()
    val chatCalls = mutableListOf<Pair<List<ChatTurn>, TaskContext>>()
    var feedbackCalls = 0
    var parentReply: () -> String = { "Упр. 3: 5 + 4 = 9." }
    val parentCalls = mutableListOf<Pair<String, String?>>()

    override suspend fun parentAnswer(task: String, page: PageImage, pageLabel: String?): String {
        parentCalls += task to pageLabel
        return parentReply()
    }

    override suspend fun recognizePage(image: PageImage): PageContent {
        recognizeCalls += image
        return page()
    }

    override suspend fun readingFeedback(result: ReadingResult, childName: String, language: Language): String {
        feedbackCalls++
        return feedback()
    }

    override suspend fun makeQuestions(text: String, language: Language, count: Int): List<String> {
        makeQuestionsCalls += Triple(text, language, count)
        return questions()
    }

    override suspend fun checkAnswer(
        text: String,
        question: String,
        answer: String,
        hintsGiven: Int,
        language: Language,
    ): AnswerVerdict {
        hintsGivenSeen += hintsGiven
        answersSeen += answer
        failCheck?.let { throw it }
        return verdicts.removeFirstOrNull() ?: AnswerVerdict(true, "Верно!")
    }

    /** Имена, с которыми вызывали беседу. */
    val chatNames = mutableListOf<String>()

    override suspend fun chat(history: List<ChatTurn>, task: TaskContext, childName: String, language: Language): String {
        chatCalls += history to task
        chatNames += childName
        return chatReply()
    }
}

class FakeSpeechInput : SpeechInput {
    private val shared = MutableSharedFlow<SpeechEvent>(extraBufferCapacity = 64)
    override val events: Flow<SpeechEvent> = shared

    var support: LanguageSupport = LanguageSupport.SUPPORTED
    val starts = mutableListOf<Pair<Language, Boolean>>()
    var stops = 0
    var released = false
    /** Что сказать сразу после stop(): как делает настоящий распознаватель. */
    var stopEmitsStopped = false

    fun emit(event: SpeechEvent) {
        shared.tryEmit(event)
    }

    override suspend fun support(language: Language) = support
    override fun start(language: Language, continuous: Boolean) {
        starts += language to continuous
    }

    override fun stop() {
        stops++
        if (stopEmitsStopped) emit(SpeechEvent.Stopped)
    }

    override fun release() {
        released = true
    }
}

class FakeSpeechOutput : SpeechOutput {
    var support: LanguageSupport = LanguageSupport.SUPPORTED
    val spoken = mutableListOf<String>()
    var stops = 0

    override suspend fun support(language: Language) = support
    override suspend fun speak(text: String, language: Language) {
        spoken += text
    }

    override fun stop() {
        stops++
    }

    override fun release() = Unit
}

class FakeHistory : HistoryStore {
    val records = mutableListOf<LessonRecord>()
    var failOnAdd: Exception? = null
    var failOnLoad: Exception? = null

    override suspend fun load(): List<LessonRecord> {
        failOnLoad?.let { throw it }
        return records.reversed()
    }

    val tasks = mutableListOf<by.semya.domashka.core.homework.TaskRecord>()

    override suspend fun loadTasks(): List<by.semya.domashka.core.homework.TaskRecord> {
        failOnLoad?.let { throw it }
        return tasks.reversed()
    }

    override suspend fun addTask(record: by.semya.domashka.core.homework.TaskRecord) {
        failOnAdd?.let { throw it }
        tasks += record
    }

    override suspend fun add(record: LessonRecord) {
        failOnAdd?.let { throw it }
        records += record
    }
}

class FakeSettings(initial: Settings = Settings()) : SettingsSource {
    private val flow = MutableStateFlow(initial)
    override val settings: StateFlow<Settings> = flow
    override fun update(transform: (Settings) -> Settings) {
        flow.value = transform(flow.value)
    }
}

class FakeSecrets : SecretsSource {
    var apiKey: String? = null
    var github: String? = null
    var storageOpen = true
    override val encryptionWorks get() = storageOpen
    override fun hasApiKey() = apiKey != null
    override fun apiKey() = apiKey
    override fun hasGithubToken() = github != null
    override fun saveApiKey(value: String?): Boolean {
        if (!storageOpen) return false
        apiKey = value?.trim()?.takeIf { it.isNotBlank() }
        return true
    }

    override fun saveGithubToken(value: String?): Boolean {
        if (!storageOpen) return false
        github = value?.trim()?.takeIf { it.isNotBlank() }
        return true
    }
}

/** Хэш «на вид»: достаточно, чтобы проверить сверку, не трогая настоящий PinCheck. */
object FakePinChecker : PinChecker {
    override fun hash(pin: String, salt: String) = "h($salt|$pin)"
    override fun matches(pin: String, salt: String, hash: String) = hash == hash(pin, salt)
}

fun fakeVault() = PinVault(FakePinChecker) { "соль" }

fun markedResult(durationMs: Long = 60_000) = ReadingResult(
    words = listOf(WordMark("дед", WordStatus.READ), WordMark("баба", WordStatus.SKIPPED)),
    durationMs = durationMs,
)
