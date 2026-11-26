package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.LanguageSupport
import by.semya.domashka.core.ai.AiException
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.diary.DiaryDraft
import by.semya.domashka.core.diary.LessonDates
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryParser
import by.semya.domashka.core.diary.DiarySource
import by.semya.domashka.core.diary.DiaryStore
import by.semya.domashka.core.diary.DiaryWeek
import by.semya.domashka.core.diary.DiaryWeeks
import by.semya.domashka.core.diary.hasHomework
import by.semya.domashka.core.eschools.EschoolsException
import by.semya.domashka.core.eschools.SchoolsSync
import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.core.pupil.PupilStore
import by.semya.domashka.core.diary.DiaryStoreException
import by.semya.domashka.core.diary.HomeworkRefs
import by.semya.domashka.core.diary.SchoolDays
import by.semya.domashka.core.diary.SchoolsByDiaryParser
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.speech.SpeechEvent
import by.semya.domashka.speech.SpeechInput
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Чем занят экран дневника, пока человек ждёт. */
enum class DiaryBusy { NONE, LOADING, SAVING, LISTENING_RESULT, READING_PHOTO, READING_SCHOOLS, PREPARING_BOOK }

/** Форма «Вписать» / «Изменить». Поля переживают поворот и перезапуск (SavedStateHandle). */
data class DiaryForm(
    /** Правится существующая запись дневника. */
    val editId: String? = null,
    /** Правится черновик из списка «Нашёл» (номер в списке), а не запись дневника. */
    val proposalIndex: Int? = null,
    val date: String,
    val subject: Subject? = null,
    /** Название предмета; нужно, когда предмет — «Другое». */
    val subjectName: String = "",
    val text: String = "",
    val page: String = "",
    val number: String = "",
    /** Страницу или номер правили руками — из текста их больше не подставляем. */
    val pageTouched: Boolean = false,
    val numberTouched: Boolean = false,
    /** № урока и время начала («8:30») — необязательные; сетка недели упорядочена по ним. */
    val lessonNumber: String = "",
    val startTime: String = "",
    val error: UiText? = null,
)

/** Найденное разбором (голос, фото, электронный дневник) — ждёт подтверждения. */
data class DiaryProposal(val source: DiarySource, val drafts: List<DiaryDraft>, val heard: String? = null)

data class DiaryUiState(
    val loading: Boolean = true,
    val today: String,
    val entries: List<DiaryEntry> = emptyList(),
    val days: List<DiaryDay> = emptyList(),
    /** Понедельник показанной недели (ISO) и сама неделя — сетка «как на schools.by». */
    val weekMonday: String = DiaryLogic.mondayOrNow(today),
    val week: DiaryWeek = DiaryWeeks.build(emptyList(), weekMonday),
    /** Ученики и выбранный: дневник показан его. */
    val pupils: List<Pupil> = emptyList(),
    val pupilId: String? = null,
    /** Есть прямой обмен с schools.by («Обновить из schools.by»). */
    val canSync: Boolean = false,
    val selectedId: String? = null,
    val form: DiaryForm? = null,
    val proposal: DiaryProposal? = null,
    val schoolsOpen: Boolean = false,
    val confirmDelete: Boolean = false,
    val busy: DiaryBusy = DiaryBusy.NONE,
    val listening: Boolean = false,
    val partial: String = "",
    val message: UiText? = null,
    val error: UiError? = null,
    /** Куда перейти после нажатия на задание; экран переходит и вызывает [DiaryViewModel.navHandled]. */
    val nav: DiaryNav? = null,
    /** Задание не нашлось в учебнике: причина и запись — для кнопки «Проверить без учебника». */
    val taskMiss: TaskMissNotice? = null,
    /** Файлы урока открытой карточки (имена; ссылки берутся заново при открытии); null — не запрашивали. */
    val attachments: List<by.semya.domashka.core.eschools.EschoolsAttachment>? = null,
    val attachmentsLoading: Boolean = false,
) {
    val selected: DiaryEntry? get() = entries.firstOrNull { it.id == selectedId }
    val isCurrentWeek: Boolean get() = weekMonday == DiaryLogic.mondayOrNow(today)
    val pupilName: String? get() = pupils.firstOrNull { it.id == pupilId }?.name
}

/** Переход по нажатию на задание: страница учебника с заданием либо обычная проверка. */
data class TaskMissNotice(val diaryId: String, val text: UiText)

/** Открыть файл или ссылку урока приложением телефона (реализация — storage/AndroidAttachmentOpener). */
fun interface AttachmentOpener {
    /** @throws java.io.IOException с текстом для экрана */
    suspend fun open(attachment: by.semya.domashka.core.eschools.EschoolsAttachment)
}

sealed interface DiaryNav {
    val diaryId: String

    data class Page(override val diaryId: String, val bookId: String, val pdfPage: Int, val note: String) : DiaryNav

    data class Check(override val diaryId: String) : DiaryNav
}

/**
 * Раздел «Дневник»: дни и задания, запись руками, голосом, с фото и из электронного дневника
 * (schools.by), карточка задания. «Проверить» открывает режим «Домашнее задание» —
 * переход делает экран по id записи.
 *
 * Открытое — карточка, форма, окно schools.by, незаконченная форма — лежит в [SavedStateHandle]:
 * поворот и перезапуск процесса возвращают на то же место. Найденное голосом и с фото
 * (до подтверждения) живёт в памяти: после «убийства» процесса его надо найти заново.
 */
class DiaryViewModel(
    private val savedState: SavedStateHandle,
    private val store: DiaryStore,
    private val parser: DiaryParser,
    private val speechInput: SpeechInput,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val today: () -> String = { LocalDate.now().toString() },
    private val refs: (String) -> Pair<String?, String?> = HomeworkRefs::extract,
    private val nextSchoolDay: (String) -> String = SchoolDays::nextSchoolDay,
    private val parseSchools: (html: String, today: String) -> List<DiaryDraft>? = SchoolsByDiaryParser::parse,
    /** Ученики; при смене выбранного дневник перечитывается. null — один дневник (старые тесты, превью). */
    private val pupils: PupilStore? = null,
    /** «Обновить из schools.by» для выбранного ученика; null — кнопки нет. */
    private val sync: SchoolsSync? = null,
    /** Поиск страницы задания в учебниках; null — нажатие сразу ведёт к проверке. */
    private val locator: TaskPageLocator? = null,
    /** Открытие файлов урока; null — кнопки «Файлы урока» нет. */
    private val opener: AttachmentOpener? = null,
) : ViewModel() {

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<DiaryUiState> = _state

    private var listeningActive = false
    private val chunks = mutableListOf<String>()
    private var retryAction: (() -> Unit)? = null

    init {
        viewModelScope.launch { speechInput.events.collect(::onSpeech) }
        viewModelScope.launch {
            _state
                .map { Persisted(it.selectedId, it.form, it.schoolsOpen, it.weekMonday) }
                .distinctUntilChanged()
                .collect(::persist)
        }
        if (savedState.get<Boolean>(ARG_NO_CHECKS) == true && savedState.get<Boolean>(KEY_NOTICE_SHOWN) != true) {
            savedState[KEY_NOTICE_SHOWN] = true
            _state.update { it.copy(message = UiText.Res(R.string.diary_nothing_to_check)) }
        }
        if (pupils == null) {
            reload()
        } else {
            viewModelScope.launch { pupils.pupils.collect { list -> _state.update { it.copy(pupils = list) } } }
            viewModelScope.launch {
                pupils.selected.map { it.id }.distinctUntilChanged().collect { id -> onPupilChanged(id) }
            }
        }
    }

    /** Выбран другой ученик: чужая карточка и форма закрываются, записи читаются заново. */
    private fun onPupilChanged(id: String) {
        val switched = _state.value.pupilId != null && _state.value.pupilId != id
        _state.update {
            if (switched) it.copy(pupilId = id, selectedId = null, form = null, proposal = null, confirmDelete = false, loading = true)
            else it.copy(pupilId = id)
        }
        reload()
    }

    /** Выбрать ученика прямо в дневнике. */
    fun selectPupil(id: String) {
        val p = pupils ?: return
        viewModelScope.launch { p.select(id) }
    }

    // ---- восстановление и сохранение состояния ------------------------------------

    private fun initialState(): DiaryUiState {
        val form = if (savedState.get<Boolean>(KEY_FORM_OPEN) == true) {
            DiaryForm(
                editId = savedState.get<String>(KEY_FORM_EDIT),
                proposalIndex = savedState.get<Int>(KEY_FORM_PROPOSAL)?.takeIf { it >= 0 },
                date = savedState.get<String>(KEY_FORM_DATE) ?: safeNextSchoolDay(today()),
                subject = savedState.get<String>(KEY_FORM_SUBJECT)?.let { n -> Subject.entries.firstOrNull { it.name == n } },
                subjectName = savedState.get<String>(KEY_FORM_SUBJECT_NAME).orEmpty(),
                text = savedState.get<String>(KEY_FORM_TEXT).orEmpty(),
                page = savedState.get<String>(KEY_FORM_PAGE).orEmpty(),
                number = savedState.get<String>(KEY_FORM_NUMBER).orEmpty(),
                pageTouched = savedState.get<Boolean>(KEY_FORM_PAGE_TOUCHED) == true,
                numberTouched = savedState.get<Boolean>(KEY_FORM_NUMBER_TOUCHED) == true,
                lessonNumber = savedState.get<String>(KEY_FORM_LESSON).orEmpty(),
                startTime = savedState.get<String>(KEY_FORM_TIME).orEmpty(),
            )
        } else {
            null
        }
        // Черновик из списка «Нашёл» в память не сохраняется: форма его правки без списка не нужна
        val usable = form?.takeIf { it.proposalIndex == null }
        return DiaryUiState(
            today = today(),
            canSync = sync != null,
            selectedId = savedState.get<String>(KEY_SELECTED),
            form = usable,
            schoolsOpen = savedState.get<Boolean>(KEY_SCHOOLS) == true,
            weekMonday = DiaryLogic.mondayOrNow(savedState.get<String>(KEY_WEEK) ?: today()),
        )
    }

    private data class Persisted(val selectedId: String?, val form: DiaryForm?, val schools: Boolean, val weekMonday: String)

    private fun persist(p: Persisted) {
        savedState[KEY_SELECTED] = p.selectedId
        savedState[KEY_SCHOOLS] = p.schools
        savedState[KEY_WEEK] = p.weekMonday
        val f = p.form
        savedState[KEY_FORM_OPEN] = f != null
        savedState[KEY_FORM_EDIT] = f?.editId
        savedState[KEY_FORM_PROPOSAL] = f?.proposalIndex ?: -1
        savedState[KEY_FORM_DATE] = f?.date
        savedState[KEY_FORM_SUBJECT] = f?.subject?.name
        savedState[KEY_FORM_SUBJECT_NAME] = f?.subjectName
        savedState[KEY_FORM_TEXT] = f?.text
        savedState[KEY_FORM_PAGE] = f?.page
        savedState[KEY_FORM_NUMBER] = f?.number
        savedState[KEY_FORM_PAGE_TOUCHED] = f?.pageTouched == true
        savedState[KEY_FORM_NUMBER_TOUCHED] = f?.numberTouched == true
        savedState[KEY_FORM_LESSON] = f?.lessonNumber
        savedState[KEY_FORM_TIME] = f?.startTime
    }

    // ---- список ---------------------------------------------------------------------

    /** Перечитать дневник: при открытии, после записи и при возвращении на экран. */
    fun reload() {
        val forPupil = _state.value.pupilId
        viewModelScope.launch {
            try {
                val list = store.load()
                // ученика переключили, пока читали: эти записи чужие
                if (forPupil != _state.value.pupilId) return@launch
                showEntries(list)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(loading = false, error = UiError(e.diaryText())) }
                retryAction = { reload() }
            }
        }
    }

    private fun showEntries(list: List<DiaryEntry>) {
        val now = today()
        _state.update {
            it.copy(
                loading = false, today = now, entries = list, days = DiaryDays.group(list, now),
                week = DiaryWeeks.build(list, it.weekMonday),
                selectedId = it.selectedId?.takeIf { id -> list.any { e -> e.id == id } },
            )
        }
    }

    fun retry() {
        val action = retryAction ?: return
        _state.update { it.copy(error = null) }
        action()
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    fun dismissError() {
        retryAction = null
        _state.update { it.copy(error = null) }
    }

    // ---- неделя ---------------------------------------------------------------------

    private fun showWeek(monday: String) =
        _state.update { it.copy(weekMonday = monday, week = DiaryWeeks.build(it.entries, monday), selectedId = null) }

    fun previousWeek() = showWeek(_state.value.week.previousMonday)

    fun nextWeek() = showWeek(_state.value.week.nextMonday)

    /** «Эта неделя»: вернуться к неделе, в которую входит сегодня. */
    fun thisWeek() = showWeek(DiaryLogic.mondayOrNow(_state.value.today))

    /**
     * Нажатие на строку урока: id записи, к проверке которой надо перейти, либо null, если задания в
     * строке нет (урок без задания — только отметка и время, проверять нечего).
     */
    fun tapTarget(id: String): String? =
        _state.value.entries.firstOrNull { it.id == id }?.takeIf { it.hasHomework }?.id

    /**
     * Нажатие на задание (критерий 6 задачи 2026-10-22): страница учебника ученика с этим заданием,
     * если она нашлась; иначе — обычная проверка. Урок без задания — ничего.
     */
    fun openTask(id: String) {
        val entry = _state.value.entries.firstOrNull { it.id == id }?.takeIf { it.hasHomework } ?: return
        val finder = locator
        if (finder == null) {
            _state.update { it.copy(nav = DiaryNav.Check(id)) }
            return
        }
        val pupilId = _state.value.pupilId
        val className = _state.value.pupils.firstOrNull { it.id == pupilId }?.className
        viewModelScope.launch {
            val found = try {
                withContext(io) {
                    finder.find(entry, pupilId, className) { _state.update { it.copy(busy = DiaryBusy.PREPARING_BOOK) } }
                }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                null
            }
            _state.update { if (it.busy == DiaryBusy.PREPARING_BOOK) it.copy(busy = DiaryBusy.NONE) else it }
            val note = entry.text.trim().ifEmpty { entry.subjectName }
            val p = found?.page
            if (p != null) {
                _state.update { it.copy(nav = DiaryNav.Page(id, p.bookId, p.pdfPage, "${entry.subjectName}: $note"), taskMiss = null) }
                return@launch
            }
            // Не нашлось — причина на экране и выбор «проверить без учебника», а не молчаливый переход
            val text = when (found?.miss) {
                TaskMiss.NO_REF -> UiText.Res(R.string.diary_task_no_ref)
                TaskMiss.NO_BOOK -> if (found.grade != null) UiText.Res(R.string.diary_task_no_book_grade, listOf(entry.subjectName, found.grade))
                else UiText.Res(R.string.diary_task_no_book, listOf(entry.subjectName))
                TaskMiss.NOT_FOUND -> UiText.Res(R.string.diary_task_not_found, listOf(found.bookTitle ?: entry.subjectName, found.what))
                null -> UiText.Res(R.string.diary_task_failed)
            }
            _state.update { it.copy(taskMiss = TaskMissNotice(id, text)) }
        }
    }

    fun navHandled() = _state.update { it.copy(nav = null) }

    fun dismissTaskMiss() = _state.update { it.copy(taskMiss = null) }

    /** «Проверить без учебника» из сообщения о ненайденном задании. */
    fun checkWithoutBook() {
        val id = _state.value.taskMiss?.diaryId ?: return
        _state.update { it.copy(taskMiss = null, nav = DiaryNav.Check(id)) }
    }

    // ---- карточка задания -----------------------------------------------------------

    fun openCard(id: String) = _state.update { it.copy(selectedId = id, message = null, error = null, attachments = null, attachmentsLoading = false) }

    /** Можно ли показать «Файлы урока» у записи. */
    fun canOpenAttachments(entry: DiaryEntry): Boolean =
        entry.hasAttachments && entry.lessonId != null && sync != null && opener != null && _state.value.pupilId != null

    /** Перечень файлов урока — запрос к e-schools при нажатии. */
    fun loadAttachments(entryId: String) {
        val entry = _state.value.entries.firstOrNull { it.id == entryId } ?: return
        val lessonId = entry.lessonId ?: return
        val pupilId = _state.value.pupilId ?: return
        val s = sync ?: return
        _state.update { it.copy(attachmentsLoading = true, error = null) }
        viewModelScope.launch {
            try {
                val list = s.lessonAttachments(pupilId, lessonId)
                _state.update { it.copy(attachments = list, attachmentsLoading = false) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(attachmentsLoading = false, error = UiError(attachmentError(e))) }
            }
        }
    }

    /** Открыть файл [name]: ссылка на скачивание живёт секунды — берётся заново и файл скачивается сразу. */
    fun openAttachment(entryId: String, name: String) {
        val entry = _state.value.entries.firstOrNull { it.id == entryId } ?: return
        val lessonId = entry.lessonId ?: return
        val pupilId = _state.value.pupilId ?: return
        val s = sync ?: return
        val o = opener ?: return
        _state.update { it.copy(attachmentsLoading = true, error = null) }
        viewModelScope.launch {
            try {
                val fresh = s.lessonAttachments(pupilId, lessonId)
                val a = fresh.firstOrNull { it.name == name }
                    ?: throw java.io.IOException("Файла «$name» у урока больше нет.")
                o.open(a)
                _state.update { it.copy(attachments = fresh, attachmentsLoading = false) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(attachmentsLoading = false, error = UiError(attachmentError(e))) }
            }
        }
    }

    private fun attachmentError(e: Exception): UiText =
        if (e is by.semya.domashka.core.eschools.EschoolsException && !e.message.isNullOrBlank()) UiText.Raw(e.message!!)
        else e.fileErrorText(R.string.error_unknown)

    fun closeCard() = _state.update { it.copy(selectedId = null, confirmDelete = false) }

    fun toggleChecked(id: String) {
        val entry = _state.value.entries.firstOrNull { it.id == id } ?: return
        mutate { store.setChecked(id, !entry.checked) }
    }

    fun askDelete() = _state.update { it.copy(confirmDelete = true) }

    fun cancelDelete() = _state.update { it.copy(confirmDelete = false) }

    fun confirmDelete() {
        val id = _state.value.selectedId ?: return
        _state.update { it.copy(confirmDelete = false, selectedId = null) }
        mutate { store.delete(id) }
    }

    /** Действие над хранилищем и перечитывание списка; сбой — на экран с «Повторить». */
    private fun mutate(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
                showEntries(store.load())
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(error = UiError(e.diaryText(), canRetry = false)) }
            }
        }
    }

    // ---- форма «Вписать» / «Изменить» -------------------------------------------------

    fun startManual() {
        _state.update {
            it.copy(form = DiaryForm(date = safeNextSchoolDay(it.today)), message = null, error = null)
        }
    }

    fun startEdit(id: String) {
        val e = _state.value.entries.firstOrNull { it.id == id } ?: return
        _state.update {
            it.copy(
                form = DiaryForm(
                    editId = e.id, date = e.date, subject = e.subject,
                    subjectName = if (e.subject == Subject.OTHER || e.subject == Subject.READING) e.subjectName else "",
                    text = e.text, page = e.page.orEmpty(), number = e.number.orEmpty(),
                    pageTouched = isManual(e.page, refs(e.text).first), numberTouched = isManual(e.number, refs(e.text).second),
                    lessonNumber = e.lessonNumber?.toString().orEmpty(), startTime = e.startTime.orEmpty(),
                ),
                message = null, error = null,
            )
        }
    }

    /** Значение расходится с тем, что даёт текст, — его правили руками, и менять его из текста нельзя. */
    private fun isManual(value: String?, fromText: String?): Boolean = value != null && value != fromText

    fun closeForm() = _state.update { it.copy(form = null) }

    private fun editForm(change: (DiaryForm) -> DiaryForm) =
        _state.update { s -> s.form?.let { s.copy(form = change(it).copy(error = null)) } ?: s }

    private fun formError(error: UiText) =
        _state.update { s -> s.form?.let { s.copy(form = it.copy(error = error)) } ?: s }

    fun onFormDate(iso: String) = editForm { it.copy(date = iso) }

    fun shiftFormDate(days: Long) = editForm { it.copy(date = DiaryDays.plusDays(it.date, days)) }

    fun onFormSubject(subject: Subject) = editForm { it.copy(subject = subject) }

    fun onFormSubjectName(name: String) = editForm { it.copy(subjectName = name) }

    /** Текст задания; страница и номер подставляются из него, пока их не правили руками. */
    fun onFormText(text: String) = editForm { f ->
        val (page, number) = refs(text)
        f.copy(
            text = text,
            page = if (f.pageTouched) f.page else page.orEmpty(),
            number = if (f.numberTouched) f.number else number.orEmpty(),
        )
    }

    fun onFormPage(page: String) = editForm { it.copy(page = page, pageTouched = page.isNotBlank()) }

    fun onFormNumber(number: String) = editForm { it.copy(number = number, numberTouched = number.isNotBlank()) }

    fun onFormLesson(value: String) = editForm { it.copy(lessonNumber = value.filter(Char::isDigit).take(2)) }

    fun onFormTime(value: String) = editForm { it.copy(startTime = by.semya.domashka.core.diary.TimeInput.typing(value)) }

    fun saveForm() {
        val f = _state.value.form ?: return
        if (_state.value.busy != DiaryBusy.NONE) return
        val subject = f.subject ?: return formError(UiText.Res(R.string.diary_form_need_subject))
        val text = f.text.trim()
        if (text.isEmpty()) return formError(UiText.Res(R.string.diary_form_need_text))
        if (DiaryDays.parse(f.date) == null) return formError(UiText.Res(R.string.diary_form_need_date))
        val name = when (subject) {
            Subject.OTHER -> f.subjectName.trim().ifEmpty { subject.title }
            Subject.READING -> LiteratureNames.selected(f.subjectName)
            else -> subject.title
        }
        val lesson = LessonFields.number(f.lessonNumber)
        if (f.lessonNumber.isNotBlank() && lesson == null) return formError(UiText.Res(R.string.diary_form_bad_lesson))
        val time = LessonFields.time(f.startTime)
        if (f.startTime.isNotBlank() && time == null) return formError(UiText.Res(R.string.diary_form_bad_time))
        val draft = DiaryDraft(
            f.date, subject, name, text, f.page.trim().ifEmpty { null }, f.number.trim().ifEmpty { null },
            lessonNumber = lesson, startTime = time,
        )

        val proposalIndex = f.proposalIndex
        if (proposalIndex != null) {
            _state.update { s ->
                val p = s.proposal
                if (p == null || proposalIndex !in p.drafts.indices) {
                    s.copy(form = null)
                } else {
                    s.copy(form = null, proposal = p.copy(drafts = p.drafts.toMutableList().also { it[proposalIndex] = draft }))
                }
            }
            return
        }

        val editId = f.editId
        _state.update { it.copy(busy = DiaryBusy.SAVING, error = null) }
        viewModelScope.launch {
            try {
                var message: UiText = UiText.Res(R.string.diary_saved)
                if (editId != null) {
                    // свежая запись из хранилища под замком, а не снимок экрана: «проверено», поставленное
                    // из «Домашнего задания», пока открыта форма, не затирается
                    store.update(editId) { old ->
                        val textChanged = old.text != text
                        val changed = textChanged || old.date != draft.date || old.subject != subject ||
                            old.subjectName != name || old.page != draft.page || old.number != draft.number
                        // поправленная вручную запись из schools.by становится MANUAL и помнит, как её
                        // выгрузили (schoolsText/schoolsDate): повторная выгрузка её не затирает и не задваивает;
                        // голос и фото остаются как были
                        val editedFromSchools = changed && old.source == DiarySource.SCHOOLS_BY
                        old.copy(
                            date = draft.date, subject = subject, subjectName = name, text = text,
                            page = draft.page, number = draft.number,
                            lessonNumber = draft.lessonNumber, startTime = draft.startTime,
                            source = if (editedFromSchools) DiarySource.MANUAL else old.source,
                            // записи, выгруженные до появления полей, получают их при первой правке
                            schoolsText = if (editedFromSchools) old.schoolsText ?: old.text else old.schoolsText,
                            schoolsDate = if (editedFromSchools) old.schoolsDate ?: old.date else old.schoolsDate,
                            checked = old.checked && !textChanged, checkedAt = old.checkedAt.takeIf { old.checked && !textChanged },
                            outcome = old.outcome.takeIf { old.checked && !textChanged },
                        )
                    }
                } else {
                    val result = store.merge(listOf(draft), DiarySource.MANUAL)
                    if (result.added == 0 && result.updated == 0) message = UiText.Res(R.string.diary_exists)
                }
                _state.update { it.copy(busy = DiaryBusy.NONE, form = null, message = message) }
                showEntries(store.load())
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(busy = DiaryBusy.NONE, error = UiError(e.diaryText(), canRetry = false)) }
            }
        }
    }

    // ---- найденное разбором: подтверждение ------------------------------------------------

    fun removeDraft(index: Int) = _state.update { s ->
        val p = s.proposal ?: return@update s
        val left = p.drafts.filterIndexed { i, _ -> i != index }
        s.copy(proposal = if (left.isEmpty()) null else p.copy(drafts = left))
    }

    fun editDraft(index: Int) {
        val d = _state.value.proposal?.drafts?.getOrNull(index) ?: return
        _state.update {
            it.copy(
                form = DiaryForm(
                    proposalIndex = index, date = d.date, subject = d.subject,
                    subjectName = if (d.subject == Subject.OTHER || d.subject == Subject.READING) d.subjectName else "",
                    text = d.text, page = d.page.orEmpty(), number = d.number.orEmpty(),
                    pageTouched = isManual(d.page, refs(d.text).first), numberTouched = isManual(d.number, refs(d.text).second),
                    lessonNumber = d.lessonNumber?.toString().orEmpty(), startTime = d.startTime.orEmpty(),
                ),
            )
        }
    }

    fun cancelProposal() = _state.update { it.copy(proposal = null, form = null) }

    fun confirmProposal() {
        val p = _state.value.proposal ?: return
        if (_state.value.busy != DiaryBusy.NONE) return
        _state.update { it.copy(busy = DiaryBusy.SAVING, error = null) }
        viewModelScope.launch {
            try {
                val r = store.merge(p.drafts, p.source)
                _state.update {
                    it.copy(
                        busy = DiaryBusy.NONE, proposal = null, schoolsOpen = false,
                        message = UiText.Res(R.string.diary_merge_result, listOf(r.added, r.updated, r.skipped)),
                    )
                }
                showEntries(store.load())
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(busy = DiaryBusy.NONE, error = UiError(e.diaryText(), canRetry = false)) }
            }
        }
    }

    /** Модель могла не выделить страницу и номер — достаём из текста задания. */
    private fun withRefs(d: DiaryDraft): DiaryDraft {
        if (d.page != null || d.number != null) return d
        val (page, number) = refs(d.text)
        return d.copy(page = page, number = number)
    }

    private fun showProposal(source: DiarySource, drafts: List<DiaryDraft>, heard: String?) {
        retryAction = null
        if (drafts.isEmpty()) {
            _state.update { it.copy(busy = DiaryBusy.NONE, message = UiText.Res(R.string.diary_none_found)) }
        } else {
            _state.update {
                it.copy(busy = DiaryBusy.NONE, proposal = DiaryProposal(source, drafts.map(::withRefs), heard), message = null)
            }
        }
    }

    /**
     * Фото и голос: задание без даты — к ближайшему уроку предмета по расписанию дневника ([LessonDates], сборка 55).
     * Дневник не прочитался — черновики как есть (следующий учебный день), разбор из-за этого не срывается.
     */
    private suspend fun placeByTimetable(source: DiarySource, drafts: List<DiaryDraft>): List<DiaryDraft> {
        if (drafts.isEmpty() || (source != DiarySource.PHOTO && source != DiarySource.VOICE)) return drafts
        val entries = try {
            withContext(io) { store.load() }
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            return drafts
        }
        return LessonDates.place(drafts, entries, today())
    }

    /** Общий ход разбора: ожидание, сбой с «Повторить», результат на подтверждение. */
    private fun runParse(busy: DiaryBusy, source: DiarySource, heard: String?, block: suspend () -> List<DiaryDraft>) {
        _state.update { it.copy(busy = busy, error = null, message = null) }
        retryAction = { runParse(busy, source, heard, block) }
        viewModelScope.launch {
            try {
                showProposal(source, placeByTimetable(source, block()), heard)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(busy = DiaryBusy.NONE, error = UiError(e.diaryText())) }
            }
        }
    }

    // ---- голос ---------------------------------------------------------------------------

    fun startListening() {
        val s = _state.value
        if (listeningActive || s.busy != DiaryBusy.NONE) return
        listeningActive = true
        viewModelScope.launch {
            _state.update { it.copy(message = null, error = null) }
            val support = try {
                speechInput.support(Language.RU)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                LanguageSupport.UNKNOWN
            }
            if (support == LanguageSupport.NOT_SUPPORTED) {
                listeningActive = false
                _state.update { it.copy(message = UiText.Res(R.string.homework_not_supported_ru)) }
                return@launch
            }
            chunks.clear()
            _state.update { it.copy(listening = true, partial = "") }
            speechInput.start(Language.RU, continuous = false)
        }
    }

    fun stopListening() {
        if (listeningActive) speechInput.stop()
    }

    fun onMicDenied() = _state.update { it.copy(message = UiText.Res(R.string.mic_denied)) }

    private fun onSpeech(event: SpeechEvent) {
        if (!listeningActive) return
        when (event) {
            SpeechEvent.Listening -> _state.update { it.copy(listening = true) }
            is SpeechEvent.Partial -> _state.update { it.copy(partial = event.text) }
            is SpeechEvent.Chunk -> {
                chunks += event.text
                _state.update { it.copy(partial = "") }
            }
            is SpeechEvent.Failed -> {
                listeningActive = false
                _state.update { it.copy(listening = false, partial = "", error = UiError(UiText.Raw(event.message), canRetry = false)) }
            }
            SpeechEvent.Stopped -> {
                listeningActive = false
                val text = chunks.joinToString(" ").trim().ifBlank { _state.value.partial.trim() }
                _state.update { it.copy(listening = false, partial = "") }
                if (text.isBlank()) {
                    _state.update { it.copy(message = UiText.Res(R.string.answer_not_heard)) }
                } else {
                    runParse(DiaryBusy.LISTENING_RESULT, DiarySource.VOICE, text) { parser.fromSpeech(text, today()) }
                }
            }
        }
    }

    // ---- фото -----------------------------------------------------------------------------

    /** Фото дневника готово: [load] читает снимок вне главного потока. */
    fun onPhoto(load: suspend () -> PageImage) {
        if (_state.value.busy != DiaryBusy.NONE) return
        runParse(DiaryBusy.READING_PHOTO, DiarySource.PHOTO, null) {
            val image = try {
                withContext(io) { load() }
            } catch (e: OutOfMemoryError) {
                throw UiIOException(UiText.Res(R.string.homework_photo_too_big), "Снимок не поместился в память")
            }
            parser.fromPhoto(image, today())
        }
    }

    fun onCameraUnavailable() = _state.update { it.copy(message = UiText.Res(R.string.homework_camera_unavailable)) }

    // ---- электронный дневник (schools.by) -------------------------------------------------

    fun openSchools() = _state.update { it.copy(schoolsOpen = true, message = null, error = null) }

    fun closeSchools() = _state.update { it.copy(schoolsOpen = false) }

    /**
     * «Выгрузить задания»: [readHtml] даёт разметку открытой страницы, [readText] — её видимый
     * текст (читаются на главном потоке, где живёт WebView). Сначала разбор по разметке; не узнана —
     * текст разбирает модель. Ничего не сохраняется, пока человек не подтвердит.
     */
    fun exportSchools(readHtml: suspend () -> String?, readText: suspend () -> String?) {
        if (_state.value.busy != DiaryBusy.NONE) return
        runParse(DiaryBusy.READING_SCHOOLS, DiarySource.SCHOOLS_BY, null) {
            val now = today()
            val html = readHtml()
            val byMarkup = if (html.isNullOrBlank()) null else {
                try {
                    withContext(io) { parseSchools(html, now) }
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    null
                }
            }
            byMarkup ?: run {
                val text = readText()
                if (text.isNullOrBlank()) throw UiIOException(UiText.Res(R.string.diary_schools_empty_page), "Страница дневника без текста")
                parser.fromDiaryPageText(text, now)
            }
        }
    }

    /**
     * «Обновить из schools.by»: уроки показанной недели выбранного ученика (вход по его логину и паролю).
     * Запись идёт в дневник ученика, чья неделя на экране, даже если его успеют переключить.
     */
    fun refreshFromSchools() {
        val s = sync ?: return
        val pupilId = _state.value.pupilId ?: pupils?.selected?.value?.id ?: return
        if (_state.value.busy != DiaryBusy.NONE) return
        val day = _state.value.weekMonday
        _state.update { it.copy(busy = DiaryBusy.READING_SCHOOLS, error = null, message = null) }
        retryAction = { refreshFromSchools() }
        viewModelScope.launch {
            try {
                val r = s.syncWeek(pupilId, day)
                retryAction = null
                _state.update {
                    it.copy(
                        busy = DiaryBusy.NONE,
                        message = if (r.holiday) UiText.Res(R.string.diary_sync_holiday)
                        else UiText.Res(R.string.diary_sync_result, listOf(r.lessons, r.merge.added, r.merge.updated)),
                    )
                }
                if (pupilId == _state.value.pupilId) showEntries(store.load())
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                val text = if (e is EschoolsException) UiText.Raw(e.message ?: "") else e.diaryText()
                _state.update { it.copy(busy = DiaryBusy.NONE, error = UiError(text)) }
            }
        }
    }

    // ---- выход ---------------------------------------------------------------------------

    /** Назад. true — шаг назад внутри раздела; false — пора уходить с экрана. */
    fun onBack(): Boolean {
        val s = _state.value
        when {
            s.listening -> stopListening()
            s.form != null -> closeForm()
            s.confirmDelete -> cancelDelete()
            s.proposal != null -> cancelProposal()
            s.schoolsOpen -> closeSchools()
            s.selectedId != null -> closeCard()
            else -> return false
        }
        return true
    }

    private fun safeNextSchoolDay(todayIso: String): String = try {
        nextSchoolDay(todayIso)
    } catch (e: Exception) {
        todayIso
    }

    private fun Throwable.diaryText(): UiText = when {
        this is AiException -> toUiText()
        this is DiaryStoreException -> UiText.Raw(message ?: "")
        else -> fileErrorText(R.string.error_unknown)
    }

    override fun onCleared() {
        speechInput.stop()
        speechInput.release()
    }

    companion object {
        /** Имя аргумента маршрута [by.semya.domashka.ui.navigation.Routes.DIARY]: показать «Непроверенных заданий нет». */
        const val ARG_NO_CHECKS = "noChecks"

        private const val KEY_SELECTED = "dn_selected"
        private const val KEY_SCHOOLS = "dn_schools"
        private const val KEY_WEEK = "dn_week"
        private const val KEY_FORM_LESSON = "dn_form_lesson"
        private const val KEY_FORM_TIME = "dn_form_time"
        private const val KEY_NOTICE_SHOWN = "dn_notice_shown"
        private const val KEY_FORM_OPEN = "dn_form_open"
        private const val KEY_FORM_EDIT = "dn_form_edit"
        private const val KEY_FORM_PROPOSAL = "dn_form_proposal"
        private const val KEY_FORM_DATE = "dn_form_date"
        private const val KEY_FORM_SUBJECT = "dn_form_subject"
        private const val KEY_FORM_SUBJECT_NAME = "dn_form_subject_name"
        private const val KEY_FORM_TEXT = "dn_form_text"
        private const val KEY_FORM_PAGE = "dn_form_page"
        private const val KEY_FORM_NUMBER = "dn_form_number"
        private const val KEY_FORM_PAGE_TOUCHED = "dn_form_page_touched"
        private const val KEY_FORM_NUMBER_TOUCHED = "dn_form_number_touched"
    }
}
