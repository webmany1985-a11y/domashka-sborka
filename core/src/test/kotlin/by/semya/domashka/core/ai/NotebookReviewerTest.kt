package by.semya.domashka.core.ai

import by.semya.domashka.core.Language
import by.semya.domashka.core.homework.DiaryCheck
import by.semya.domashka.core.homework.DiaryCheckMode
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.homework.TaskOutcome
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

// Сборка 74: «Проверить» из дневника — выбор режима по предмету и проверка тетради с тремя оценками.
class NotebookReviewerTest {
    private val vision = cfg(model = "vision-model")
    private val chat = cfg(model = "chat-model")
    private val photo = PageImage(ByteArray(2048) { 5 })

    private fun ok(content: String) =
        HttpReply(200, """{"choices":[{"message":{"content":${Json.encodeToString(kotlinx.serialization.serializer<String>(), content)}}}],"usage":{"prompt_tokens":10,"completion_tokens":5}}""")

    private fun reviewer(t: AiTransport, pauses: MutableList<Long> = mutableListOf()) =
        NotebookReviewer(t, pause = { pauses += it }) { task -> if (task == AiTask.VISION) vision else chat }

    // Настоящие записи дневника (Иван, 2 класс; Анна, 8 класс)
    private val math = DiaryTask(Subject.MATH, "Математика", "с. 45, № 3, 5", Language.RU, grade = 2)
    private val physics = DiaryTask(Subject.OTHER, "Физика", "§12, с. 55, упр. 8 (1, 2)", Language.RU, grade = 8)

    // ---------- режим по предмету ----------

    @Test
    fun `literature of 2nd grade is reading check, others are notebook`() {
        assertEquals(DiaryCheckMode.READING, DiaryCheck.modeFor("Литературное чтение", 2))
        assertEquals(DiaryCheckMode.READING, DiaryCheck.modeFor("Русская литература (литературное чтение)", 2))
        assertEquals(DiaryCheckMode.READING, DiaryCheck.modeFor("Беларуская літаратура (літаратурнае чытанне)", 2))
        assertEquals(DiaryCheckMode.NOTEBOOK, DiaryCheck.modeFor("Математика", 2))
        assertEquals(DiaryCheckMode.NOTEBOOK, DiaryCheck.modeFor("Русский язык", 2))
        assertEquals(DiaryCheckMode.NOTEBOOK, DiaryCheck.modeFor("Беларуская мова", 2))
        assertEquals(DiaryCheckMode.NOTEBOOK, DiaryCheck.modeFor("Человек и мир", 2))
        // Литература старших классов — письменное задание, норма 2 класса к ней не относится
        assertEquals(DiaryCheckMode.NOTEBOOK, DiaryCheck.modeFor("Русская литература", 8))
        // Класс неизвестен — проверка тетради (норма чтения применяется только к 2 классу)
        assertEquals(DiaryCheckMode.NOTEBOOK, DiaryCheck.modeFor("Литературное чтение", null))
        // Сборка 75: «наизусть» в задании литературы — режим стихотворения, любой класс
        assertEquals(DiaryCheckMode.POEM, DiaryCheck.modeFor("Литературное чтение", 2, "с. 30, выучить наизусть"))
        assertEquals(DiaryCheckMode.POEM, DiaryCheck.modeFor("Русская литература", 8, "Есенин «Берёза» — наизусть"))
        assertEquals(DiaryCheckMode.POEM, DiaryCheck.modeFor("Беларуская літаратура", 2, "вывучыць верш на памяць".replace("на памяць", "напамяць")))
        assertEquals(DiaryCheckMode.POEM, DiaryCheck.modeFor("Литературное чтение", 2, "выучить стихотворение"))
        assertEquals(DiaryCheckMode.READING, DiaryCheck.modeFor("Литературное чтение", 2, "с. 30–31, читать"))
        // «Наизусть» по русскому языку — не стихотворение (правило, словарные слова)
        assertEquals(DiaryCheckMode.NOTEBOOK, DiaryCheck.modeFor("Русский язык", 2, "правило наизусть"))
    }

    // ---------- обращение ----------

    @Test
    fun `review goes to VISION with photo and diary task, parses three scores`() = runBlocking {
        val t = FakeTransport(ok("""{"legible":true,"correctness":4,"neatness":5,"literacy":3,"reply":"Почти всё верно. Проверь второй пример и точку в конце.","mistakes":["во втором примере — проверь вычитание","в ответе задачи нет точки"]}"""))
        val r = reviewer(t).review(math, photo)
        assertEquals(1, t.calls.size)
        val body = t.calls[0].body
        assertTrue(body.contains("\"vision-model\""))
        assertTrue(body.contains("data:image/jpeg;base64,"))
        assertTrue("задание из дневника в запросе", body.contains("с. 45, № 3, 5"))
        assertTrue(body.contains("2 класса"))
        assertTrue(r.legible)
        assertEquals(4, r.correctness)
        assertEquals(5, r.neatness)
        assertEquals(3, r.literacy)
        assertEquals(2, r.mistakes.size)
        assertFalse(r.allRight)
        assertEquals(TaskOutcome.DONE_WITH_MISTAKES, r.outcome)
    }

    @Test
    fun `textbook page goes to prompt and older pupil grade is named`() {
        val p = NotebookReviewPrompts.system(physics.copy(pageText = "§ 12. Электризация тел.\nУпражнение 8\n1. Почему…"))
        assertTrue(p.contains("<страница_учебника>"))
        assertTrue(p.contains("Электризация тел"))
        assertTrue(p.contains("8 класса"))
        assertTrue(p.contains("«Физика»"))
        val noPage = NotebookReviewPrompts.system(physics)
        assertFalse(noPage.contains("<страница_учебника>"))
        assertTrue(noPage.contains("Страницы учебника нет"))
        val long = NotebookReviewPrompts.system(physics.copy(pageText = "а".repeat(20_000)))
        assertTrue(long.length < 20_000)
    }

    @Test
    fun `belarusian subject asks answer in belarusian`() {
        val p = NotebookReviewPrompts.system(DiaryTask(Subject.BELARUSIAN, "Беларуская мова", "пр. 12", Language.BE, 2))
        assertTrue(p.contains("па-беларуску"))
    }

    @Test
    fun `all right without mistakes is DONE`() {
        val r = NotebookReviewPrompts.parse("""{"legible":true,"correctness":5,"neatness":4,"literacy":5,"reply":"Молодец, всё верно!","mistakes":[]}""", Language.RU)
        assertTrue(r.allRight)
        assertEquals(TaskOutcome.DONE, r.outcome)
    }

    @Test
    fun `top correctness with real mistake is lowered, illegible note is not a mistake`() {
        val r = NotebookReviewPrompts.parse("""{"correctness":5,"neatness":5,"literacy":5,"reply":"","mistakes":["в третьей строке — слово «шына»: проверь букву после ш"]}""", Language.RU)
        assertEquals(4, r.correctness)
        assertEquals("Есть ошибки — посмотри разбор ниже и исправь.", r.reply)
        val n = NotebookReviewPrompts.parse("""{"correctness":5,"neatness":4,"literacy":5,"reply":"Хорошо","mistakes":["Неразборчиво: последнее слово"]}""", Language.RU)
        assertEquals(5, n.correctness)
        assertFalse("неразборчивое место — пункт в списке, «без ошибок» не ставится", n.allRight)
    }

    @Test
    fun `unreadable photo has no scores and no outcome`() {
        val r = NotebookReviewPrompts.parse("""{"legible":false,"correctness":null,"neatness":null,"literacy":null,"reply":"","mistakes":[]}""", Language.RU)
        assertFalse(r.legible)
        assertNull(r.correctness)
        assertNull(r.outcome)
        assertTrue(r.reply.startsWith("Не могу разобрать"))
    }

    @Test
    fun `scores are clamped and parsed from strings`() {
        val r = NotebookReviewPrompts.parse("""Думаю… {"correctness":"4/5","neatness":7,"literacy":"4,6","reply":"Ок","mistakes":[]}""", Language.RU)
        assertEquals(4, r.correctness)
        assertEquals(5, r.neatness)
        assertEquals(5, r.literacy)
        val zero = NotebookReviewPrompts.parse("""{"correctness":0,"neatness":"плохо","literacy":2,"reply":"Ок","mistakes":[]}""", Language.RU)
        assertEquals(1, zero.correctness)
        assertNull(zero.neatness)
    }

    @Test
    fun `garbage reply is retried once then format error`() = runBlocking {
        val pauses = mutableListOf<Long>()
        val t = FakeTransport(ok("не знаю"), ok("""{"legible":true,"correctness":5,"neatness":5,"literacy":5,"reply":"Отлично","mistakes":[]}"""))
        val r = reviewer(t, pauses).review(math, photo)
        assertEquals(2, t.calls.size)
        assertEquals(1, pauses.size)
        assertTrue(r.allRight)
        val bad = FakeTransport(ok("не знаю"))
        try {
            reviewer(bad).review(math, photo)
            fail("ожидалась ошибка формата")
        } catch (e: AiException) {
            assertEquals(AiException.Kind.FORMAT, e.kind)
        }
    }

    @Test
    fun `no network surfaces NETWORK error for the screen`() = runBlocking {
        val t = FakeTransport(AiException(AiException.Kind.NETWORK, "Нет связи"))
        try {
            reviewer(t).review(math, photo)
            fail("ожидалась ошибка сети")
        } catch (e: AiException) {
            assertEquals(AiException.Kind.NETWORK, e.kind)
        }
    }
}

// Сборка 75: текст стихотворения со страницы учебника.
class PoemTextFinderTest {
    private fun ok(content: String) =
        HttpReply(200, """{"choices":[{"message":{"content":${Json.encodeToString(kotlinx.serialization.serializer<String>(), content)}}}],"usage":{"prompt_tokens":10,"completion_tokens":5}}""")

    private fun finder(t: AiTransport) =
        PoemTextFinder(t, pause = {}) { task -> if (task == AiTask.VISION) cfg(model = "vision") else cfg(model = "chat") }

    private val page = "А. Пушкин\nУж небо осенью дышало,\nУж реже солнышко блистало,\nВопросы и задания\n1. Какое время года?"

    @Test
    fun `page text goes to CHAT and poem is parsed`() = runBlocking {
        val t = FakeTransport(ok("""{"found":true,"title":"А. Пушкин. Уж небо осенью дышало","text":"Уж небо осенью дышало,\n  Уж реже солнышко блистало,"}"""))
        val p = finder(t).find("с. 30, выучить наизусть", Language.RU, page, null)
        assertTrue(t.calls[0].body.contains("\"chat\""))
        assertFalse(t.calls[0].body.contains("data:image"))
        assertTrue(t.calls[0].body.contains("выучить наизусть"))
        assertEquals("Уж небо осенью дышало,\nУж реже солнышко блистало,", p.text)
        assertEquals("А. Пушкин. Уж небо осенью дышало", p.title)
    }

    @Test
    fun `scan without text goes to VISION with image`() = runBlocking {
        val t = FakeTransport(ok("""{"found":true,"title":"","text":"Строка"}"""))
        finder(t).find("наизусть", Language.RU, "  ", PageImage(ByteArray(10)))
        assertTrue(t.calls[0].body.contains("\"vision\""))
        assertTrue(t.calls[0].body.contains("data:image/jpeg;base64,"))
    }

    @Test
    fun `no poem on page is a clear message without retry`() = runBlocking {
        val t = FakeTransport(ok("""{"found":false,"title":"","text":""}"""))
        try {
            finder(t).find("наизусть", Language.RU, page, null)
            fail("ожидалась ошибка")
        } catch (e: AiException) {
            assertEquals(AiException.Kind.BAD_REQUEST, e.kind)
            assertTrue(e.message!!.contains("не нашлось стихотворения"))
        }
        assertEquals(1, t.calls.size)
    }
}
