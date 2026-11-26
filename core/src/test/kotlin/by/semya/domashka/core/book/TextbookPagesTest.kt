package by.semya.domashka.core.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Страницы учебника в том виде, как их отдаёт :app (строки, отступ слева пробелами, '\t' между
 * колонками): текст собственный, но с теми же особенностями, что у учебника с портала —
 * «Ђ» вместо ударения, строка правообладателя, номер страницы вверху или внизу,
 * стихи в две колонки, вопросы с переносами, словарик, страница-картинка.
 */
class TextbookPagesTest {
    private val footer = "        Правообладатель Национальный институт образования"

    private val birds = listOf("Птицы", "Гуси", "Утки", "Журавли", "Ласточки", "Скворцы", "Грачи", "Аисты", "Дрозды", "Чайки", "Лебеди", "Цапли")

    private fun prose(n: Int) = listOf(
        "  Осенью в лесу стало тихо. ${birds[n]} улетели на юг,",
        "а ёжик приготовил тёплую норку и запас яблок на",
        "всю зиму. Он работал с утра до вечера, не жалея",
        "лап. Давным-давно ёжики так живут: кто заранее запас-",
        "ся, тот не ску-",
        "чает. Вот и сказал ёжик со-",
        "седям: «Зима пришла, а мы к ней готовы». Белка",
        "кивнула ему из дупла, а заяц сказал, что завтра",
        "придёт в гости. Номер $n — запомните его.",
    )

    private fun pages(): List<String> = listOf(
        "", // 0: обложка — картинка
        "  Чтение\n  Учебник для второго класса\n$footer\n", // 1: титул без номера
        prose(0).joinToString("\n") + "\n$footer\n", // 2: страница без номера, перед первой нумерованной
        // 3: печатная страница 1 — стих в две колонки, ударения, номер внизу
        "  Купая малыша, напевают:\n" +
            " Вода-царица,\tС гуЂся вода,\n" +
            " Всем помощница!\tС лебедя вода,\n" +
            " Помогала лугам,\tС моего дитяЂти\n" +
            " Помогай и нам!\tВся худобаЂ.\n" +
            "     Вся худобаЂ — все болезни.\n" +
            "     1\n$footer\n",
        // 4: страница 2 — номер вверху, вопросы с переносами, пояснение слова
        "     2\n" +
            "  Весёлые пестушки, потешки, песенки, интересные\n" +
            "скороговорки и остроумные загадки, мудрые посло-\n" +
            "вицы и сказки найдёте вы в этой стране. А сочи-\n" +
            "нили их люди.\n" +
            "     ПОТЕШКИ\n" +
            "  Не плачь, детка,\n" +
            "  Прискачет белка,\n" +
            "  Принесёт орешки\n" +
            "  Тебе для потешки.\n" +
            "     ПотешаЂть — развлекать, смешить.\n" +
            "       1. Прочитайте, какие слова гово-\n" +
            "       рят ребёнку, лаская его.\n" +
            "       2. Какие ещё ласковые слова мож-\n" +
            "но сказать малышу?\n" +
            "3. Как вы понимаете слова: вода «всем по-\n" +
            "мощница»?\n" +
            "$footer\n",
        // 5: страница 3 — проза, номер внизу
        prose(3).joinToString("\n") + "\n    3\n$footer\n",
        // 6: страница 4 — без текста (картинка)
        "      4\n$footer\n",
        // 7: страница 5
        prose(5).joinToString("\n") + "\n    5\n$footer\n",
        // 8..12: ещё страницы
        "    6\n" + prose(6).joinToString("\n") + "\n$footer\n",
        prose(7).joinToString("\n") + "\n    7\n$footer\n",
        "    8\n" + prose(8).joinToString("\n") + "\n$footer\n",
        prose(9).joinToString("\n") + "\n    9\n$footer\n",
        "    10\n" + prose(10).joinToString("\n") + "\n$footer\n",
        prose(11).joinToString("\n") + "\n    11\n$footer\n",
    )

    private fun fragments(): List<BookFragment> =
        TextbookPages.build(pages())!!.flatMap { it.fragments }

    private fun byLabel(label: String) = fragments().single { it.pageLabel == label }

    @Test
    fun everyPageIsOneFragmentWithPrintedNumber() {
        val chapters = TextbookPages.build(pages())!!
        val frags = chapters.flatMap { it.fragments }
        // обложка и титул отброшены, у страницы перед «1» номер выведен из сдвига нет (она 0)
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11"), frags.mapNotNull { it.pageLabel }.filter { it != "0" })
        assertTrue(frags.none { it.text.contains("Правообладатель") })
        assertEquals(listOf("Страницы 1–10", "Страница 11"), chapters.map { it.title }.takeLast(2))
    }

    @Test
    fun pageNumberAtTopAndBottomAndFooterAreRemovedFromText() {
        for (f in fragments()) {
            assertFalse(f.text, f.text.lines().any { it.trim().matches(Regex("\\d{1,2}")) })
            assertFalse(f.text, f.text.contains("Правообладатель"))
        }
        assertEquals("2", fragments().first { it.text.startsWith("Весёлые пестушки") }.pageLabel)
    }

    @Test
    fun fontAccentBecomesCombiningAccentAfterVowel() {
        val text = byLabel("1").text
        assertTrue(text, text.contains("С гу́ся вода"))
        assertTrue(text, text.contains("С моего дитя́ти"))
        assertTrue(text, text.contains("Вся худоба́."))
        assertFalse(text.contains('Ђ'))
    }

    @Test
    fun twoColumnVerseIsReadColumnByColumnAndKeepsLines() {
        val lines = byLabel("1").text.lines()
        val left = lines.indexOf("Вода-царица,")
        assertEquals(listOf("Вода-царица,", "Всем помощница!", "Помогала лугам,", "Помогай и нам!"), lines.subList(left, left + 4))
        assertEquals("С гу́ся вода,", lines[left + 4])
    }

    @Test
    fun glossLineIsLeftOutOfReadingText() {
        assertFalse(byLabel("1").text.contains("все болезни"))
        assertFalse(byLabel("2").text.contains("развлекать"))
    }

    @Test
    fun wordBreaksAreGluedAndCompoundKeepsHyphen() {
        val text = byLabel("3").text
        assertTrue(text, text.contains("соседям"))
        assertTrue(text, text.contains("запасся, тот не скучает"))
        assertTrue(text, text.contains("Давным-давно"))
        assertFalse(text, text.contains("со-\n"))
        val p2 = byLabel("2").text
        assertTrue(p2, p2.contains("пословицы и сказки найдёте вы в этой стране. А сочинили их люди."))
    }

    @Test
    fun proseIsOneLineButVerseStaysByLines() {
        val p2 = byLabel("2").text.lines()
        assertEquals("ПОТЕШКИ", p2[1])
        assertEquals(listOf("Не плачь, детка,", "Прискачет белка,", "Принесёт орешки", "Тебе для потешки."), p2.subList(2, 6))
        assertTrue(p2[0].startsWith("Весёлые пестушки, потешки, песенки, интересные скороговорки"))
    }

    @Test
    fun numberedQuestionsGoToQuestionsNotText() {
        val f = byLabel("2")
        assertEquals(
            listOf(
                "Прочитайте, какие слова говорят ребёнку, лаская его.",
                "Какие ещё ласковые слова можно сказать малышу?",
                "Как вы понимаете слова: вода «всем помощница»?",
            ),
            f.questions,
        )
        assertFalse(f.text.contains("Прочитайте"))
        assertFalse(f.text.contains("малышу"))
        assertTrue(byLabel("3").questions.isEmpty())
    }

    @Test
    fun pageWithoutTextInsideBookKeepsScanFragmentWithLabel() {
        val f = byLabel("4")
        assertEquals("", f.text)
        assertEquals(6, f.pdfPage) // индекс страницы PDF с 0: её картинку прочитает модель
    }

    @Test
    fun coverAndLeadingPagesWithoutLabelAreHandledByPrintedOffset() {
        val frags = fragments()
        // страница 2 PDF (индекс 2) — до первой нумерованной: печатный номер 0 → null
        assertNull(frags.first { it.text.startsWith("Осенью") }.pageLabel)
    }

    @Test
    fun bookWithoutPrintedNumbersIsNotTextbook() {
        val plain = listOf(prose(0), prose(1), prose(2), prose(3)).map { it.joinToString("\n") }
        assertNull(TextbookPages.build(plain))
    }

    @Test
    fun heavyPagesOfNovelAreNotTextbook() {
        val longLine = "слово ".repeat(40).trim()
        val page = { n: Int -> List(12) { longLine }.joinToString("\n") + "\n    $n\n" } // около 480 слов на странице
        assertNull(TextbookPages.build((1..8).map(page)))
    }

    @Test
    fun builderUsesPageModeForTextbookAndOldModeOtherwise() {
        val chapters = PdfBookBuilder.build(pages())
        assertTrue(chapters.flatMap { it.fragments }.any { it.pageLabel == "3" })
        val plain = PdfBookBuilder.build(listOf(prose(0).joinToString("\n")))
        assertTrue(plain.flatMap { it.fragments }.all { it.pageLabel == null })
    }

    @Test
    fun mojibakeCoverTitleIsRestored() {
        assertEquals("ЛИТЕРАТУРНОЕ", TextbookPages.fixChars("ËÈÒÅÐÀÒÓÐÍÎÅ"))
        assertEquals("Hello", TextbookPages.fixChars("Hello"))
    }

    @Test
    fun fontIconsAndThinSpacesAreCleaned() {
        assertEquals("слово для чтения", TextbookPages.fixChars("слово для чтения"))
        assertEquals("ва́ля", TextbookPages.fixChars("ва՛ля"))
    }

    @Test
    fun plainTextWithPageNumbersWithoutOffsetOrFootersStaysOrdinaryBook() {
        // номер страницы совпадает с её номером в файле, колонтитулов нет — обычный PDF, не учебник
        val pages = (1..8).map { n -> prose(n).joinToString("\n") + "\n$n" }
        assertNull(TextbookPages.build(pages))
    }

    // Учебник 8 класса: страница длиннее 260 слов, но строка правообладателя есть — это учебник (22.10.2026)
    @Test fun longPagesOfNioTextbookAreStillATextbook() {
        val words = (1..320).joinToString(" ") { "слово$it" }
        val pages = (1..6).map { n -> "  § $n. Тема\n  $words.\n$footer\n  ${n + 10}\n" }
        val chapters = TextbookPages.build(pages)
        assertTrue(chapters != null)
        val flat = chapters!!.flatMap { it.fragments }
        assertTrue(flat.any { it.pageLabel == "11" })
        // а без строки правообладателя такие страницы — обычная книга
        assertTrue(TextbookPages.build(pages.map { it.replace(footer, "") }) == null)
    }
}
