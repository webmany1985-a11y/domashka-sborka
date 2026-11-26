package by.semya.domashka.core.reading

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class ReadingAlignerTest {
    private fun statuses(r: ReadingResult) = r.words.map { it.status }
    private val R = WordStatus.READ
    private val S = WordStatus.SKIPPED
    private val M = WordStatus.MISREAD

    private val text = "Мама мыла раму. Рама была чистая!"

    @Test
    fun exactReading() {
        val r = ReadingAligner.align(text, listOf("мама мыла раму рама была чистая"), 12_000)
        assertEquals(listOf("Мама", "мыла", "раму.".trimEnd('.'), "Рама", "была", "чистая"), r.words.map { it.text })
        assertEquals(List(6) { R }, statuses(r))
        assertEquals(0, r.notReachedCount)
        assertEquals(30, r.wordsPerMinute) // 6 слов за 12 с
    }

    @Test
    fun skippedWordInside() {
        val r = ReadingAligner.align(text, listOf("мама мыла рама была чистая"), 10_000)
        assertEquals(listOf(R, R, S, R, R, R), statuses(r))
        assertEquals(1, r.skippedCount)
        assertEquals(1, r.skippedInsideCount)
        assertEquals(0, r.notReachedCount)
    }

    @Test
    fun substitution() {
        val r = ReadingAligner.align(text, listOf("мама купила раму рама была чистая"), 10_000)
        assertEquals(listOf(R, M, R, R, R, R), statuses(r))
        assertEquals("купила", r.words[1].heard)
        assertEquals(1, r.misreadCount)
    }

    @Test
    fun repeatedPhraseDoesNotTurnTailIntoSkipped() {
        val r = ReadingAligner.align(
            text,
            listOf("мама мыла раму", "мама мыла раму рама была чистая"),
            15_000,
        )
        assertEquals(List(6) { R }, statuses(r))
    }

    @Test
    fun repeatInTheMiddleAndExtraWords() {
        val ref = "Жил был старик со старухой у самого синего моря"
        val spoken = "жил был старик со старик со старухой ну у самого синего моря"
        val r = ReadingAligner.align(ref, listOf(spoken), 20_000)
        assertEquals(List(9) { R }, statuses(r))
    }

    @Test
    fun yoAndYe() {
        val r = ReadingAligner.align("Ёжик нёс ёлку", listOf("ежик нес елку"), 5_000)
        assertEquals(List(3) { R }, statuses(r))
        val r2 = ReadingAligner.align("Ежик нес елку", listOf("Ёжик нёс ёлку"), 5_000)
        assertEquals(List(3) { R }, statuses(r2))
    }

    @Test
    fun punctuationQuotesAndDashes() {
        val ref = "«Здравствуй, лес!» — сказал Иван. Он (тихо) вошёл…"
        val r = ReadingAligner.align(ref, listOf("здравствуй лес сказал иван он тихо вошел"), 9_000)
        assertEquals(listOf("Здравствуй", "лес", "сказал", "Иван", "Он", "тихо", "вошёл"), r.words.map { it.text })
        assertEquals(List(7) { R }, statuses(r))
    }

    @Test
    fun hyphenatedWord() {
        val ref = "Кто-то из-за угла вышел"
        val together = ReadingAligner.align(ref, listOf("кто то из за угла вышел"), 6_000)
        assertEquals(listOf("Кто-то", "из-за", "угла", "вышел"), together.words.map { it.text })
        assertEquals(List(4) { R }, statuses(together))
        val hyphen = ReadingAligner.align(ref, listOf("кто-то из-за угла вышел"), 6_000)
        assertEquals(List(4) { R }, statuses(hyphen))
    }

    @Test
    fun closeFormsCountAsRead() {
        // окончание искажено распознавателем
        val r = ReadingAligner.align("Красивая птица летела высоко", listOf("красивый птица летела высоко"), 6_000)
        assertEquals(List(4) { R }, statuses(r))
        // а другое слово — нет
        val far = ReadingAligner.align("Красивая птица", listOf("красивая корова"), 4_000)
        assertEquals(listOf(R, M), statuses(far))
        assertEquals("корова", far.words[1].heard)
    }

    @Test
    fun shortDifferentWordsAreNotClose() {
        val r = ReadingAligner.align("Он вышел на двор", listOf("она вышел но двор"), 4_000)
        assertEquals(listOf(M, R, M, R), statuses(r))
    }

    @Test
    fun numbersAsDigitsVersusWords() {
        val r = ReadingAligner.align("У Ивана 3 яблока и 12 груш", listOf("у ивана три яблока и двенадцать груш"), 7_000)
        assertEquals(List(7) { R }, statuses(r))
        val reverse = ReadingAligner.align("Было пять конфет", listOf("было 5 конфет"), 3_000)
        assertEquals(List(3) { R }, statuses(reverse))
        val all = (0..20).map { it.toString() }.joinToString(" ")
        val words = "ноль один два три четыре пять шесть семь восемь девять десять " +
            "одиннадцать двенадцать тринадцать четырнадцать пятнадцать шестнадцать " +
            "семнадцать восемнадцать девятнадцать двадцать"
        assertEquals(List(21) { R }, statuses(ReadingAligner.align(all, listOf(words), 20_000)))
        // другое число — замена
        val wrong = ReadingAligner.align("Было 5 конфет", listOf("было шесть конфет"), 3_000)
        assertEquals(listOf(R, M, R), statuses(wrong))
    }

    @Test
    fun belarusianText() {
        val ref = "Ў нашым двары ўзышло сонца. Мама сказала: «Дзякуй, дзіця!»"
        val spoken = "ў нашым двары ўзышло сонца мама сказала дзякуй дзіця"
        val r = ReadingAligner.align(ref, listOf(spoken), 10_000)
        assertEquals(List(9) { R }, statuses(r))
        assertEquals("Ў", r.words[0].text)
        // і и ў сохраняются как буквы, а не вырезаются
        assertEquals("дзіця", r.words.last().text.lowercase())
        // распознаватель дал «и» вместо «і» — близко
        val near = ReadingAligner.align("дзіця", listOf("дзитя"), 1_000)
        assertEquals(listOf(R), statuses(near))
        // белорусские числительные
        val n = ReadingAligner.align("У класе 2 дзяўчынкі і 3 хлопчыкі", listOf("у класе дзве дзяўчынкі і тры хлопчыкі"), 8_000)
        assertEquals(List(7) { R }, statuses(n))
    }

    @Test
    fun apostropheInBelarusianWord() {
        val r = ReadingAligner.align("Аб’ём і п'яніна", listOf("абём і пяніна"), 3_000)
        assertEquals(List(3) { R }, statuses(r))
    }

    @Test
    fun stoppedInTheMiddleMarksTailAsNotReached() {
        val r = ReadingAligner.align(text, listOf("мама мыла раму"), 6_000)
        assertEquals(listOf(R, R, R, S, S, S), statuses(r))
        assertEquals(3, r.notReachedCount)
        assertEquals(3, r.skippedCount)
        assertEquals(0, r.skippedInsideCount)
    }

    @Test
    fun skipInsideAndTailAreSeparated() {
        val r = ReadingAligner.align(text, listOf("мама раму рама"), 6_000)
        assertEquals(listOf(R, S, R, R, S, S), statuses(r))
        assertEquals(2, r.notReachedCount)
        assertEquals(1, r.skippedInsideCount)
    }

    @Test
    fun emptyInput() {
        val noSpeech = ReadingAligner.align(text, emptyList(), 3_000)
        assertEquals(List(6) { S }, statuses(noSpeech))
        assertEquals(6, noSpeech.notReachedCount)
        assertEquals(0, noSpeech.wordsPerMinute)

        val blankChunks = ReadingAligner.align(text, listOf("", "  "), 3_000)
        assertEquals(List(6) { S }, statuses(blankChunks))

        val noText = ReadingAligner.align("  — «» … ", listOf("что-то сказал"), 3_000)
        assertTrue(noText.words.isEmpty())
        assertEquals(0, noText.notReachedCount)

        assertEquals(0, ReadingAligner.align("", emptyList(), 0).words.size)
    }

    @Test
    fun chunksFromRestartsAreJoinedInOrder() {
        val r = ReadingAligner.align(text, listOf("мама мыла", "", "раму", "рама была чистая"), 10_000)
        assertEquals(List(6) { R }, statuses(r))
    }

    @Test
    fun longTextIsFastAndAccurate() {
        val vocabulary = listOf("лес", "река", "солнце", "птицы", "ветер", "трава", "облака", "дорога", "светит", "поёт")
        val ref = (0 until 300).joinToString(" ") { "${vocabulary[it % vocabulary.size]}${it / 10}x" }
        // ребёнок пропустил каждое 50-е слово и перечитал одну фразу
        val tokens = ref.split(" ").toMutableList()
        val spoken = ArrayList<String>()
        tokens.forEachIndexed { i, w ->
            if (i % 50 != 49) spoken.add(w.lowercase())
            if (i == 120) spoken.addAll(tokens.subList(115, 121).map { it.lowercase() })
        }
        val start = System.nanoTime()
        val r = ReadingAligner.align(ref, listOf(spoken.joinToString(" ")), 150_000)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("слишком долго: $ms мс", ms < 2_000)
        assertEquals(300, r.words.size)
        assertEquals(6, r.skippedCount)
        assertEquals(294, r.readCount)
        // 5 пропусков внутри + последнее слово (i = 299)
        assertEquals(1, r.notReachedCount)
    }

    @Test
    fun resultKeepsDuration() {
        assertEquals(7_777L, ReadingAligner.align("а б в", listOf("а б в"), 7_777).durationMs)
    }

    // ---- составные числа и порядковые ----

    private fun read(ref: String, spoken: String) = ReadingAligner.align(ref, listOf(spoken), 10_000)

    @Test
    fun compoundNumberWordsVersusDigits() {
        // слов текста пять, распознано «25» одним словом: одно к многим
        val r = read("У меня двадцать пять яблок", "у меня 25 яблок")
        assertEquals(List(5) { R }, statuses(r))
        // и наоборот
        assertEquals(List(4) { R }, statuses(read("У меня 25 яблок", "у меня двадцать пять яблок")))
        assertEquals(List(2) { R }, statuses(read("тридцать дней", "30 дней")))
        assertEquals(List(2) { R }, statuses(read("30 дней", "тридцать дней")))
        assertEquals(List(3) { R }, statuses(read("сто двадцать три", "123")))
        assertEquals(listOf(R), statuses(read("123", "сто двадцать три")))
        assertEquals(List(2) { R }, statuses(read("двести рублей", "200 рублей")))
        assertEquals(listOf(R, R), statuses(read("девяносто девять", "99")))
        assertEquals(listOf(R), statuses(read("99", "девяносто девять")))
    }

    @Test
    fun compoundNumbersInBelarusian() {
        assertEquals(List(4) { R }, statuses(read("Маё дваццаць пяць яблыкаў", "маё 25 яблыкаў")))
        assertEquals(listOf(R, R), statuses(read("трыццаць адзін", "31")))
        assertEquals(listOf(R), statuses(read("31", "трыццаць адзін")))
    }

    @Test
    fun compoundNumberErrorsStillCounted() {
        val wrong = read("25 яблок", "двадцать шесть яблок")
        assertEquals(listOf(M, R), statuses(wrong))
        assertEquals("26", wrong.words[0].heard)
        val skipped = read("двадцать пять яблок", "яблок")
        assertEquals(listOf(S, S, R), statuses(skipped))
        assertEquals(0, skipped.notReachedCount)
        // два числа подряд — два числа, а не одно
        assertEquals(listOf(R, R), statuses(read("3 5", "три пять")))
    }

    @Test
    fun ordinals() {
        assertEquals(listOf(R, R), statuses(read("1-й класс", "первый класс")))
        assertEquals(listOf(R, R), statuses(read("первый класс", "1-й класс")))
        assertEquals(List(3) { R }, statuses(read("Второго мая вышли", "2-го мая вышли")))
        assertEquals(listOf(R, R), statuses(read("2-м ряду", "втором ряду")))
        assertEquals(listOf(R, R), statuses(read("21-е мая", "двадцать первое мая")))
        assertEquals(List(3) { R }, statuses(read("двадцать первое мая", "21-е мая")))
        assertEquals(listOf(R, R), statuses(read("31-го декабря", "тридцать первого декабря")))
        assertEquals(listOf(R, R), statuses(read("3-я четверть", "третья четверть")))
        assertEquals(listOf(R), statuses(read("3-я", "трэцяя")))
        assertEquals(listOf(R), statuses(read("5-й", "пятый")))
        // Google пишет порядковое цифрой без окончания: «21 число», «5 в очереди»
        assertEquals(List(3) { R }, statuses(read("двадцать первое число", "21 число")))
        assertEquals(List(4) { R }, statuses(read("Он пятый в очереди", "он 5 в очереди")))
        assertEquals(listOf(M, R), statuses(read("первый класс", "2 класс")))
        // другое порядковое — замена
        assertEquals(listOf(M, R), statuses(read("1-й класс", "второй класс")))
        // обычные слова на «сем-», «шест-» числами не считаются
        val words = read("Семья несла шесты", "семья несла шесты")
        assertEquals(List(3) { R }, statuses(words))
        assertEquals(listOf(M, R, R), statuses(read("семья несла шесты", "7 несла шесты")))
    }

    // ---- разбивка слов, предлоги, переносы ----

    @Test
    fun noSpaceAfterComma() {
        val r = read("Мама,папа,я", "мама папа я")
        assertEquals(listOf("Мама", "папа", "я"), r.words.map { it.text })
        assertEquals(List(3) { R }, statuses(r))
        // десятичная дробь остаётся одним словом
        assertEquals(listOf("1,5"), read("1,5", "1,5").words.map { it.text })
    }

    @Test
    fun prepositionsWithFleetingVowel() {
        assertEquals(List(6) { R }, statuses(read("Я был во дворе со всеми", "я был в дворе с всеми")))
        assertEquals(List(4) { R }, statuses(read("Он шёл к лесу", "он шел ко лесу")))
        assertEquals(List(4) { R }, statuses(read("Он шёл ко лесу", "он шел к лесу")))
        assertEquals(List(3) { R }, statuses(read("Думал об этом", "думал о этом")))
        assertEquals(List(3) { R }, statuses(read("Думал обо мне", "думал об мне")))
        assertEquals(List(3) { R }, statuses(read("Шёл со мной", "шел с мной")))
        // а разные предлоги — не одно и то же
        assertEquals(listOf(R, M, R), statuses(read("шёл в лес", "шел на лес")))
    }

    @Test
    fun hyphenAtLineBreakIsGlued() {
        val r = read("Я люблю чи-\nтать книги", "я люблю читать книги")
        assertEquals(listOf("Я", "люблю", "читать", "книги"), r.words.map { it.text })
        assertEquals(List(4) { R }, statuses(r))
        // обычный дефис внутри строки остаётся
        assertEquals(listOf("из-за", "угла"), read("из-за угла", "из за угла").words.map { it.text })
    }

    @Test
    fun stressMarkIsIgnoredInComparisonButStaysInShownWord() {
        val r = ReadingAligner.align("С гу\u0301ся вода́. Вся худоба\u0301.", listOf("с гуся вода вся худоба"), 6_000)
        assertEquals(List(5) { R }, statuses(r))
        // знак ударения — часть слова на экране, в том числе в конце слова
        assertEquals(listOf("С", "гу\u0301ся", "вода\u0301", "Вся", "худоба\u0301"), r.words.map { it.text })
    }

    @Test
    fun syllableSplitWordIsCheckedWholeAndShownAsInBook() {
        // учебник 2 класса печатает новые слова по слогам: «пры-го-жы-я», «на-лі-ва-лі-ся»
        val r = ReadingAligner.align("Яблыкі пры-го-жы-я на-лі-ва́-лі-ся.", listOf("яблыкі прыгожыя наліваліся"), 6_000)
        assertEquals(listOf("Яблыкі", "пры-го-жы-я", "на-лі-ва́-лі-ся"), r.words.map { it.text })
        assertEquals(listOf(R, R, R), statuses(r))
        // слово из двух частей через дефис по-прежнему сверяется по частям
        val two = ReadingAligner.align("Кто-то пришёл.", listOf("кто то пришёл"), 3_000)
        assertEquals(listOf(R, R), statuses(two))
    }
}
