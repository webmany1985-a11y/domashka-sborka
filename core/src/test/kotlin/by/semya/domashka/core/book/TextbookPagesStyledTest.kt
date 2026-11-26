package by.semya.domashka.core.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Раскладки настоящих страниц учебников НИО (977 «Литературное чтение» 2 кл. стр. 10–11, 19–22;
 * 1215 «Літаратурнае чытанне» стр. 20, 104; 1028 стр. 35–36, 64; хрестоматия 1192) — текст
 * пересказан своими словами, устройство страницы сохранено: отступы, переносы и метки шрифта,
 * которые ставит :app (S — мелкий кегль, O — первый знак строки не основным шрифтом: полужирный
 * номер вопроса, полужирный курсив слова в пояснении, гарнитура заданий).
 */
class TextbookPagesStyledTest {
    private val s = TextbookPages.SMALL_FONT.toString()
    private val o = TextbookPages.OTHER_FONT.toString()
    private val footer = "$s$o        Правообладатель Национальный институт образования"

    private fun page(n: Int, vararg lines: String) = lines.joinToString("\n") + "\n$footer\n$s                       $n\n"

    private fun pages(): List<String> = listOf(
        "", // обложка
        // 1 (977 стр. 19): нумерованные скороговорки основным шрифтом — произведение, не вопросы
        page(
            1,
            "$o           СКОРОГОВОРКИ",
            "  Прочитайте внимательно это слово. Оно",
            "состоит из двух частей. Читать надо сна-",
            "чала тихо, а затем громко.",
            "  1. Три сороки у реки трещат.",
            "  2. У кота хвост густой.",
            "  3. Пять котят",
            "  Ловят у пруда пять утят.",
            "  4. Мышка в норке шуршит,",
            "  А у норки кот сидит.",
            "  5. Носит Даша в дом дрова.",
            "  6. Всех скороговорок не перескажешь",
            "да не перечитаешь.",
        ),
        // 2 (977 стр. 20): пояснение вверху, вопросы с полужирным номером, правило, загадка 1
        page(
            2,
            "$o     Дро́вни — сани для перевозки дров и",
            "     груза.",
            "$o       1. Какие звуки повторяются",
            "       в каждой скороговорке?",
            "$o       2. Прочитайте скороговорки сна-",
            "чала тихо, а потом быстро.",
            "${o}3. Прочитайте каждую с улыбкой.",
            "$o   Скороговорки помогают научиться чётко",
            " произносить звуки.",
            "$o              ЗАГАДКИ",
            "  1. Расстелен платок,",
            "  Рассыпан горох.",
        ),
        // 3 (977 стр. 21): загадки 2–4 основным шрифтом, затем вопросы «1.», «2.»
        page(
            3,
            "  2. Меня все ждут,",
            "  А только приду,",
            "  Прячутся в тень.",
            "  3. Кто ходит ночь",
            "  И ходит день,",
            "  Не зная,",
            "  Что такое лень?",
            "  4. Ножек четыре,",
            "  Шляпка одна.",
            "$o       1. Подумайте над загадками.",
            "       Рассмотрите рисунки и найдите отгадки.",
            "${o}2. Что нужно, чтобы отгадывать",
            "загадки?",
        ),
        // 4 (977 стр. 10–11, 22): страница начинается хвостом вопросов прошлого произведения,
        // пункты плана внутри вопроса, стих с короткими строками, вопросы следующего, ненумерованный вопрос
        page(
            4,
            "${o}3. Попробуйте сочинить загадку по",
            "плану:",
            "  1. Загадайте предмет (зверя, рас-",
            "     тение).",
            "  2. Опишите его.",
            "${o}4. Выучите песенку.",
            "$o           Колыбельная",
            "  Баю-бай, баю-бай,",
            "  Да",
            "  Спи, малыш, засыпай.",
            "  А я",
            "  Тихо песню спою.",
            "$o       1. Кому поют песенку?",
            "$o       2. Какие ласковые слова вы нашли",
            "в песенке?",
            "Что вам показалось в песенке самым нежным?",
            "${o}А",
        ),
        // 5 (1215 стр. 20): пояснение мелким кеглем; предложение рассказа с тире — основным шрифтом
        page(
            5,
            "$s$o Шпа-ко́ў-ня — жыллё для шпакоў,",
            "$s$o прымацаванае на дрэве.",
            "$s$o Прачытайце назву. Пра каго гэты",
            "$s$o тэкст? Паслухайце апавяданне.",
            "$o      Шпак і Верабей",
            "$s$o     Аўтар Казачнік",
            "  Восень. Аднойчы Шпак сказаў Вераб’ю:",
            "  — Лячу ў вырай. Бывай!",
            "  Шпако́ўня спадабалася Вераб’ю — цёп-",
            "лая, утульная.",
            "  А Верабей застаўся.",
        ),
        // 6 (1215 стр. 22, 1028 стр. 64): вопросы гарнитурой заданий, ненумерованный вопрос, задание с планом
        page(
            6,
            "$s${o}1. Чаму Шпак паляцеў у вырай?",
            "$s${o}2. З якой просьбай звярнуўся Верабей",
            "$s$o да суседа?",
            "$s$o Чаму птушкі вяртаюцца дадому?",
            "$o        Составьте рассказ",
            "  Про кота или собаку по плану:",
            "     1. Где вы его видели?",
            "     2. Какие у него повадки?",
            "     3. Чем он вас удивил?",
        ),
        // 7 (977 стр. 56): перечень заданий продолжается вверху следующей страницы
        page(
            7,
            "     4. Что вы чувствуете к нему?",
            "  Наступила весна. Прилетели птицы, и в саду стало",
            "шумно и весело.",
        ),
        // 8 (1215 стр. 104): титул раздела — эпиграф мелким курсивом с тире и восклицанием
        page(
            8,
            "$o        ЗІМА",
            "$s$o   Ой, зіма, ты — чараўніца,",
            "$s$o   Колькі радасці нясеш!",
            "$s$o              Паэт Вершаў.",
        ),
        // 9 (1192, 1028 стр. 35): знак сноски у слова, сноска мелким шрифтом, разрядка, переносы;
        // в конце страницы вопрос оборван на полуслове
        page(
            9,
            "  Бабушка прядёт кудель1 у окна, а внучки",
            "давно всё про-",
            "читали. — Скажи-",
            "ка, бабушка, сказку! — просят они. В комнат-",
            "ке тепло.",
            "  О т г а д к и: заяц, ёж.",
            "$s 1 Кудель – волокна льна для прядения.",
            "${o}1. Выберите животное (кошка, собака,",
        ),
        // 10: начало страницы — конец вопроса прошлой страницы
        page(
            10,
            "хомяк). Опишите его по плану:",
            "     1. Внешний вид.",
            "     2. Повадки.",
            "  Утром пошёл дождь. Все остались дома и",
            "играли в лото.",
        ),
    )

    private val book by lazy { TextbookPages.build(pages())!!.flatMap { it.fragments } }

    private fun p(label: String) = book.single { it.pageLabel == label }

    @Test
    fun numberedTongueTwistersAndRiddlesStayInReadingText() {
        val p1 = p("1")
        assertTrue(p1.questions.isEmpty())
        val lines = p1.text.lines()
        assertTrue(p1.text, lines.contains("1. Три сороки у реки трещат."))
        assertTrue(p1.text, lines.contains("3. Пять котят"))
        assertTrue(p1.text, lines.contains("6. Всех скороговорок не перескажешь да не перечитаешь."))
        // вступление основным шрифтом остаётся текстом, хоть и начинается с «Прочитайте»
        assertTrue(p1.text, p1.text.contains("Прочитайте внимательно это слово."))

        assertTrue(p("2").text, p("2").text.lines().contains("1. Расстелен платок,"))
        val p3 = p("3").text.lines()
        assertTrue(p3.toString(), p3.containsAll(listOf("2. Меня все ждут,", "3. Кто ходит ночь", "Что такое лень?", "4. Ножек четыре,")))
    }

    @Test
    fun boldNumberedQuestionsGoToQuestionsWithTheirContinuation() {
        assertEquals(
            listOf(
                "Какие звуки повторяются в каждой скороговорке?",
                "Прочитайте скороговорки сначала тихо, а потом быстро.",
                "Прочитайте каждую с улыбкой.",
            ),
            p("2").questions,
        )
        assertEquals(
            listOf("Подумайте над загадками. Рассмотрите рисунки и найдите отгадки.", "Что нужно, чтобы отгадывать загадки?"),
            p("3").questions,
        )
        assertFalse(p("3").text.contains("Подумайте"))
        // правило в рамке (первое слово полужирное) — текст, а не вопрос
        assertTrue(p("2").text.contains("Скороговорки помогают научиться чётко произносить звуки."))
    }

    @Test
    fun pageStartingWithTailOfQuestionsKeepsNextWorkQuestionsOutOfText() {
        val p4 = p("4")
        assertEquals(
            listOf(
                "Попробуйте сочинить загадку по плану: 1. Загадайте предмет (зверя, растение). 2. Опишите его.",
                "Выучите песенку.",
                "Кому поют песенку?",
                "Какие ласковые слова вы нашли в песенке?",
                "Что вам показалось в песенке самым нежным?",
            ),
            p4.questions,
        )
        val text = p4.text.lines()
        assertEquals(listOf("Колыбельная", "Баю-бай, баю-бай,", "Да", "Спи, малыш, засыпай.", "А я", "Тихо песню спою."), text)
    }

    @Test
    fun glossInSmallFontGoesToGlossaryButStorySentenceWithDashStays() {
        val p5 = p("5")
        assertEquals(listOf("Шпа-ко́ў-ня — жыллё для шпакоў, прымацаванае на дрэве."), p5.glossary)
        assertTrue(p5.text, p5.text.contains("Шпако́ўня спадабалася Вераб’ю — цёплая, утульная."))
        assertFalse(p5.text.contains("жыллё для шпакоў"))
        assertEquals(listOf("Прачытайце назву. Пра каго гэты тэкст? Паслухайце апавяданне."), p5.questions)
        assertTrue(p5.text.startsWith("Шпак і Верабей\nАўтар Казачнік\n"))

        assertEquals(listOf("Дро́вни — сани для перевозки дров и груза."), p("2").glossary)
        assertFalse(p("2").text.contains("Дро́вни"))
    }

    @Test
    fun questionsInTaskFontUnnumberedQuestionAndPlanList() {
        assertEquals(
            listOf(
                "Чаму Шпак паляцеў у вырай?",
                "З якой просьбай звярнуўся Верабей да суседа?",
                "Чаму птушкі вяртаюцца дадому?",
                "Составьте рассказ Про кота или собаку по плану:",
                "Где вы его видели?",
                "Какие у него повадки?",
                "Чем он вас удивил?",
            ),
            p("6").questions,
        )
        assertEquals("", p("6").text)
        // перечень заданий продолжается на следующей странице
        assertEquals(listOf("Что вы чувствуете к нему?"), p("7").questions)
        assertEquals("Наступила весна. Прилетели птицы, и в саду стало шумно и весело.", p("7").text)
    }

    @Test
    fun sectionTitleEpigraphIsNotGlossOrQuestion() {
        val p8 = p("8")
        assertTrue(p8.questions.isEmpty())
        assertTrue(p8.glossary.isEmpty())
        assertTrue(p8.text, p8.text.contains("Ой, зіма, ты — чараўніца,"))
        assertTrue(p8.text.contains("Колькі радасці нясеш!"))
    }

    @Test
    fun footnoteGoesToGlossaryAndItsMarkLeavesTheWord() {
        val p9 = p("9")
        assertEquals(listOf("Кудель – волокна льна для прядения."), p9.glossary)
        assertTrue(p9.text, p9.text.contains("Бабушка прядёт кудель у окна"))
        assertFalse(p9.text.contains("кудель1"))
    }

    @Test
    fun hyphenAtLineEndIsGluedUnlessParticleAndLetterSpacingIsJoined() {
        val text = p("9").text
        assertTrue(text, text.contains("давно всё прочитали."))
        assertTrue(text, text.contains("Скажи-ка, бабушка"))
        assertTrue(text, text.contains("В комнатке тепло."))
        assertTrue(text, text.contains("Отгадки: заяц, ёж."))
    }

    @Test
    fun questionBrokenAtPageEndIsCompletedFromNextPage() {
        assertEquals("Выберите животное (кошка, собака, хомяк). Опишите его по плану: 1. Внешний вид. 2. Повадки.", p("9").questions.last())
        val p10 = p("10")
        assertTrue(p10.questions.isEmpty())
        assertEquals("Утром пошёл дождь. Все остались дома и играли в лото.", p10.text)
    }

    @Test
    fun decorativeLetterInOtherFontIsDroppedButShortVerseLinesStay() {
        val text = p("4").text.lines()
        assertTrue(text.contains("Да"))
        assertTrue(text.contains("А я"))
        assertFalse(text.contains("А"))
    }

    @Test
    fun withoutFooterOrPortalQuestionsAndGlossesStayText() {
        // печатные номера со сдвигом, но ни правообладателя, ни признака портала — обычная книга по страницам
        val plain = pages().map { it.replace(footer + "\n", "") }
        val frags = TextbookPages.build(plain)!!.flatMap { it.fragments }
        assertTrue(frags.all { it.questions.isEmpty() && it.glossary.isEmpty() })
        assertTrue(frags.single { it.pageLabel == "3" }.text.contains("Подумайте над загадками."))
        // книга с портала — выделяются и без строки правообладателя
        val portal = TextbookPages.build(plain, fromPortal = true)!!.flatMap { it.fragments }
        assertEquals(2, portal.single { it.pageLabel == "3" }.questions.size)
    }

    @Test
    fun markersNeverReachTextOfOrdinaryPdf() {
        val ordinary = PdfBookBuilder.build(listOf("${s}Короткая книга без номеров страниц, но с метками шрифта.\n${o}Вторая строка текста."))
        val text = ordinary.flatMap { it.fragments }.joinToString { it.text }
        assertFalse(text.contains(TextbookPages.SMALL_FONT))
        assertFalse(text.contains(TextbookPages.OTHER_FONT))
        assertTrue(text.contains("Короткая книга"))
    }

    @Test
    fun footerPagesCountsMarkedFooters() {
        assertEquals(10, TextbookPages.footerPages(pages()))
        assertEquals(0, TextbookPages.footerPages(listOf("текст", "")))
    }

    @Test
    fun latinGlyphAfterVowelIsAccentInAnthology() {
        assertEquals("Околе́ла", TextbookPages.fixChars("ОколеGла"))
        assertEquals("И́нда", TextbookPages.fixChars("ИWнда"))
        assertEquals("сигнал GPS", TextbookPages.fixChars("сигнал GPS"))
    }
}

/** Резервное правило без меток шрифта: вопросы и пункты произведения различаются по форме пунктов. */
class TextbookPagesUnstyledTest {
    private val footer = "        Правообладатель Национальный институт образования"

    private fun page(n: Int, vararg lines: String) = lines.joinToString("\n") + "\n$footer\n    $n\n"

    private val pages = listOf(
        "",
        page(1, "     ЗАГАДКИ", "  1. Кто ходит ночь", "  И ходит день?", "  2. Ножек четыре,", "  Шляпка одна.", "  3. Не куст,", "  а с листиками."),
        page(2, "  1. Прочитайте загадки ещё раз.", "  2. Какие отгадки вы нашли?", "  3. Почему загадки интересны?"),
        page(3, "  Весной в лесу тихо и светло. Птицы поют, ручьи бегут", "по оврагам, а солнце греет землю."),
        page(4, "  Летом дети отдыхают у реки и собирают ягоды в", "лесу вместе с бабушкой и дедушкой."),
    )

    @Test
    fun riddlesStayTextAndQuestionListGoesToQuestions() {
        val frags = TextbookPages.build(pages)!!.flatMap { it.fragments }
        val p1 = frags.single { it.pageLabel == "1" }
        assertTrue(p1.questions.isEmpty())
        assertTrue(p1.text, p1.text.lines().contains("1. Кто ходит ночь"))
        val p2 = frags.single { it.pageLabel == "2" }
        assertEquals(listOf("Прочитайте загадки ещё раз.", "Какие отгадки вы нашли?", "Почему загадки интересны?"), p2.questions)
        assertEquals("", p2.text)
    }
}
