package by.semya.domashka.core.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskInBookTest {
    @Test fun refsFromRealHomework() {
        // Задания из журнала с телефона 22.10.2026
        assertEquals(TaskInBook.Refs("10", "82"), TaskInBook.refs("§10,11, упр. 82"))
        assertEquals(TaskInBook.Refs("11", "91"), TaskInBook.refs("§11, пр. 91"))
        assertEquals(TaskInBook.Refs("12", null), TaskInBook.refs("§12"))
        assertEquals(TaskInBook.Refs("5.2", null), TaskInBook.refs("§5.2"))
        assertEquals(TaskInBook.Refs(null, "1.339"), TaskInBook.refs("№1.339 в,г №1.347"))
        assertEquals(TaskInBook.Refs(null, "105"), TaskInBook.refs("№105"))
        assertEquals(TaskInBook.Refs(null, "9"), TaskInBook.refs("упр.9 (8,9)"))
        assertEquals(true, TaskInBook.refs("пересказ").isEmpty)
    }

    @Test fun findsParagraphHeadingNotReference() {
        val pages = mapOf(0 to "Повторите § 12 дома.", 1 to "§ 1. Начало", 2 to "§ 12. Наречие", 3 to "§ 120. Иное")
        assertEquals(2, TaskInBook.find(pages, TaskInBook.Refs("12", null)))
        assertNull(TaskInBook.find(pages, TaskInBook.Refs("13", null)))
    }

    @Test fun exerciseAfterParagraphAndBelarusianName() {
        val pages = mapOf(0 to "82. чужой перечень", 1 to "§ 11\nтекст", 2 to "Практыкаванне 82. Выпішыце")
        assertEquals(2, TaskInBook.find(pages, TaskInBook.Refs("11", "82")))
        // без параграфа «82.» в начале строки не берётся — только названное упражнение
        assertEquals(2, TaskInBook.find(pages, TaskInBook.Refs(null, "82")))
    }

    /** Информатика 8 класса (журнал с телефона 22.10.2026, сборка 21): «§5.2» не нашлось, «§5» — оглавление. */
    private val informatika = mapOf(
        8 to "                           СОДЕРЖ АНИЕ\n" +
            "§ 5. Оператор цикла . . . . . . . . . . . . . . . . . . . . 32\n" +
            "    5.1. Оператор цикла с предусловием . . . . . . . . . . . —\n" +
            "    5.2. Оператор цикла с параметром . . . . . . . . . . . . 33\n" +
            "    5.3. Решение задач с использованием оператора цикла . . . 35",
        37 to "32 Глава 1. Основы алгоритмизации и программирования\n" +
            "                          § 5. Оператор цикла\n" +
            "                                        5.1. Оператор цикла с предусловием",
        38 to "                                        33§ 5. Оператор цикла\n" +
            "   Этапы выполнения задания.\n" +
            "5.2. Оператор цикла с параметром\n" +
            "       Пример 5.2.",
        40 to "                                        35§ 5. Оператор цикла\n" +
            "   Внесите изменения в программу из примера 5.2.",
    )

    @Test fun subsectionHeadedWithoutParagraphSign() {
        assertEquals(38, TaskInBook.find(informatika, TaskInBook.refs("§5.2")))
    }

    @Test fun paragraphNotFromTableOfContents() {
        assertEquals(37, TaskInBook.find(informatika, TaskInBook.refs("§5")))
    }

    @Test fun unknownSubsectionFallsBackToParagraph() {
        assertEquals(37, TaskInBook.find(informatika, TaskInBook.refs("§5.7")))
        assertNull(TaskInBook.find(informatika, TaskInBook.refs("§6.1")))
    }

    @Test fun tableOfContentsWithWideOrEllipsisLeader() {
        val pages = mapOf(
            2 to "§ 3. Дроби .   .   .   .   .   . 40\n§ 4. Проценты… 52",
            44 to "§ 3. Дроби",
            56 to "§ 4. Проценты",
        )
        assertEquals(44, TaskInBook.find(pages, TaskInBook.refs("§3")))
        assertEquals(56, TaskInBook.find(pages, TaskInBook.refs("§4")))
    }

    @Test fun subsectionNotTakenFromExerciseNumbersOutsideParagraph() {
        // Математика: «1.2. Решите…» — упражнение главы 1; заголовка «§ 1» нет — пункт «§1.2» не находится
        val math = mapOf(10 to "1.1. Найдите значение\n1.2. Решите уравнение", 11 to "1.3. Докажите")
        assertNull(TaskInBook.find(math, TaskInBook.refs("§1.2")))
        // «§ 2» есть, пункт «2.1» — только в главе 1 (до «§ 2») и внутри «§ 2»: берётся внутри
        val book = mapOf(3 to "2.1. Упражнение главы 1", 7 to "§ 2. Степень", 8 to "2.1. Степень с натуральным показателем")
        assertEquals(8, TaskInBook.find(book, TaskInBook.refs("§2.1")))
    }

    @Test fun mathNumberWithDot() {
        val pages = mapOf(0 to "1.338. Решите\n1.339. Найдите", 1 to "1.347. Докажите")
        assertEquals(0, TaskInBook.find(pages, TaskInBook.Refs(null, "1.339")))
        assertEquals(1, TaskInBook.find(pages, TaskInBook.Refs(null, "1.347")))
        assertNull(TaskInBook.find(pages, TaskInBook.Refs(null, "1.33")))
    }

    // ---- Сборка 66: физика 8 класса (Анна), задание «§12, с. 55» открывало оглавление -----------------------
    // Строки — из текста страниц учебника на телефоне (pages.txt, 13.11.2026), сокращённо.

    private val physics = mapOf(
        8 to "3\nОглавление\n§ 10. Испарение. Факторы, влияю-\nщие на скорость испарения . . . . . . . 40\n" +
            "§ 11. Кипение жидкостей. Удельная\nтеплота парообразования . . . . . . . . . 44\n" +
            "Глава 2. Электромагнитные явления\n§ 12. Электризация тел. Взаимодей-\nствие зарядов . . . . . . . . . . 52\n" +
            "§ 13. Проводники и диэлектрики . . . 56",
        11 to "Тепловые явления6\nтекст\nВнутренняя энергия§1.",
        17 to "Тепловые явления12\nтекст\nТеплопроводность§ 3.",
        27 to "Тепловые явления 22\n§ 6.\nтекст",
        45 to "Тепловые явления40\n§ 10.\nтекст",
        56 to "Правообладатель Адукацыя і выхаванне",
        57 to "Электромагнитные явления52\nтекст\nВзаимодействие зарядов§ 12.",
        58 to "Электромагнитные явления 53\nтекст",
        59 to "Электромагнитные явления54\nтекст\nГлавные выводы",
        60 to "Электромагнитные явления 55\nтекст\nРис. 3",
        61 to "Электромагнитные явления56\nтекст\nи диэлектрики§ 13.",
        107 to "Электромагнитные явления 102\nМы знаем (см. § 18), что значение этой работы\n§ 26.",
    )

    @Test fun refsWithPageRangesAndSeveralNumbers() {
        assertEquals(TaskInBook.Refs("12", null), TaskInBook.refs("§12, с. 55"))
        assertEquals(TaskInBook.Refs("1", "7"), TaskInBook.refs("§1-11, упр. 7 (9,10), упр. 9 (10)"))
        assertEquals(TaskInBook.Refs("8", "160"), TaskInBook.refs("§8,9,№160,161"))
        assertEquals(TaskInBook.Refs("4", "26"), TaskInBook.refs("§ 4, 5. Упр. 26"))
        assertEquals(TaskInBook.Refs("7", null), TaskInBook.refs("§7, вопросы 1-4 на стр.46"))
        assertEquals(TaskInBook.Refs("5", "3"), TaskInBook.refs("п. 5, упр. 3"))
        assertEquals(TaskInBook.Refs(null, "91"), TaskInBook.refs("пр. 91"))
    }

    @Test fun paragraphSkipsWrappedTableOfContents() {
        // Было: 8 (оглавление) — первая половина перенесённой строки «§ 12. …Взаимодей-» без отточия
        assertEquals(57, TaskInBook.find(physics, TaskInBook.Refs("12", null)))
        assertEquals(45, TaskInBook.find(physics, TaskInBook.Refs("10", null)))
        assertEquals(61, TaskInBook.find(physics, TaskInBook.Refs("13", null)))
    }

    @Test fun paragraphSignAtEndOfLine() {
        assertEquals(17, TaskInBook.find(physics, TaskInBook.Refs("3", null)))
        assertEquals(11, TaskInBook.find(physics, TaskInBook.Refs("1", null)))
        assertEquals(27, TaskInBook.find(physics, TaskInBook.Refs("6", null)))
        // ссылка «(см. § 18)» — не заголовок
        assertNull(TaskInBook.find(physics, TaskInBook.Refs("18", null)))
        assertEquals(107, TaskInBook.find(physics, TaskInBook.Refs("26", null)))
    }

    @Test fun printedNumberInRunningHeader() {
        // «Электромагнитные явления 55» и «Тепловые явления8»: номер слит с колонтитулом, сдвиг 5
        assertEquals(5, TaskInBook.runningHeaderOffset(physics))
        assertEquals(60, TaskInBook.pageByPrintedNumber(physics, 55))
        assertEquals(57, TaskInBook.pageByPrintedNumber(physics, 52))
        // страницы за пределами файла нет
        assertNull(TaskInBook.pageByPrintedNumber(physics, 500))
    }

    @Test fun printedNumberNeedsEnoughHeaders() {
        // Две страницы с числом в начале — не колонтитул
        val pages = mapOf(0 to "Рис. 3\nтекст", 1 to "Задача 7\nтекст", 2 to "текст", 3 to "текст", 4 to "текст")
        assertNull(TaskInBook.runningHeaderOffset(pages))
        assertNull(TaskInBook.pageByPrintedNumber(pages, 3))
    }

    @Test fun numberedItemOnPage() {
        assertEquals(true, TaskInBook.hasNumberedItem("текст\n1. Найдите", "1"))
        assertEquals(true, TaskInBook.hasNumberedItem("№ 5 Решите", "5"))
        assertEquals(true, TaskInBook.hasNumberedItem("Упражнение 12. Вычислите", "12"))
        assertEquals(false, TaskInBook.hasNumberedItem("12. Вычислите", "1"))
        assertEquals(false, TaskInBook.hasNumberedItem("рис. 1 показывает", "1"))
    }

    @Test fun exerciseInsideParagraphBeforeNamedElsewhere() {
        // Химия 8 класса: вопросы к § 12 — «3. Составьте…», а «Задание 3» есть в практической работе в конце книги
        val pages = mapOf(
            57 to "§ 12. Оксиды.",
            60 to "Вопросы и задания\n1. Какие вещества\n3. Составьте формулы",
            61 to "§ 13. Химические свойства кислотных оксидов",
            207 to "Практическая работа 2\nЗадание 3. Проведите опыт",
        )
        assertEquals(60, TaskInBook.find(pages, TaskInBook.Refs("12", "3")))
        // параграфа нет — по-прежнему названное упражнение
        assertEquals(207, TaskInBook.find(pages, TaskInBook.Refs(null, "3")))
    }
}
