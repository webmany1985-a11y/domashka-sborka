package by.semya.domashka.core.eschools

import by.semya.domashka.core.homework.Subject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

/**
 * Образцы составлены по полям открытого клиента (client.ts), а не записаны с живого сервера —
 * из облака diary.e-schools.by недоступен. dannye заменяет их записанными ответами с телефона.
 */
class EschoolsParserTest {
    private val week = """
        [{"date":"2026-10-19T00:00:00+03:00","day_of_week":1,"neizvestno":{"a":1},"slots":[
          {"lesson_uuid":"u1","number":1,"start_time":"8:30:00","subject_title":"Математика",
           "homework":"с. 34, упр. 5","topic":"Сложение","lesson_mark":{"uuid":"m1","mark":9}},
          {"lesson_uuid":"u2","number":"2","start_time":"09:25","subject_title":"Физическая культура и здоровье",
           "homework":"","lesson_mark":null},
          {"lesson_uuid":"u3","number":3,"subject_title":null}
        ]}]
    """.trimIndent()

    @Test fun lessonsParsedTolerantly() {
        val l = EschoolsParser.lessons(week)
        assertEquals(2, l.size)
        assertEquals(EschoolsLesson("2026-10-19", 1, "08:30", "Математика", "с. 34, упр. 5", "9", "Сложение", "u1"), l[0])
        assertEquals(2, l[1].number); assertNull(l[1].homework); assertNull(l[1].mark)
    }

    @Test fun lessonsToDrafts() {
        val d = EschoolsParser.toDrafts(EschoolsParser.lessons(week))
        assertEquals(Subject.MATH, d[0].subject); assertEquals("34", d[0].page); assertEquals("5", d[0].number)
        assertEquals(1, d[0].lessonNumber); assertEquals("08:30", d[0].startTime); assertEquals("9", d[0].mark)
        assertEquals(Subject.OTHER, d[1].subject); assertEquals("", d[1].text)
    }

    @Test fun garbageGivesParseWithBody() {
        try {
            EschoolsParser.lessons("<html>Вход</html>"); fail()
        } catch (e: EschoolsException) {
            assertEquals(EschoolsException.Kind.PARSE, e.kind)
            assertEquals("<html>Вход</html>", e.rawBody)
        }
    }

    @Test fun weeksAndCurrentWeek() {
        // 2026-10-19 00:00 по Минску = 1792357200 с; метки в секундах и в мс читаются одинаково
        val weeks = EschoolsParser.weeks(
            """[{"uuid":"w1","start_ts":1792357200,"end_ts":1792961999},{"uuid":"w2","start_ts":1792962000000,"end_ts":1793566799000}]""",
        )
        assertEquals("w1", EschoolsParser.weekFor(weeks, "2026-10-21")?.uuid)
        assertEquals("w2", EschoolsParser.weekFor(weeks, "2026-10-26")?.uuid)
        assertNull(EschoolsParser.weekFor(weeks, "2026-12-01"))
    }

    @Test fun firstWeekStartsOnTuesdayAndMondayStillFindsIt() {
        // «01 сентября – 06 сентября» начинается со вторника (журнал 22.10.2026); загрузка четверти шла с понедельника 31.08
        val tue = java.time.LocalDate.parse("2026-09-01").atStartOfDay(java.time.ZoneId.of("Europe/Minsk")).toInstant().toEpochMilli()
        val sunEnd = tue + 6 * 86_400_000L - 1
        val weeks = EschoolsParser.weeks("""[{"uuid":"first","start_ts":$tue,"end_ts":$sunEnd}]""")
        assertEquals("first", EschoolsParser.weekFor(weeks, "2026-08-31")?.uuid)
        assertEquals("first", EschoolsParser.weekFor(weeks, "2026-09-03")?.uuid)
        // Следующая календарная неделя в дневнике отсутствует (как каникулы) — null, без захвата соседней
        assertNull(EschoolsParser.weekFor(weeks, "2026-09-07"))
    }

    @Test fun calendarFromServerMatchesBuiltInCalendar() {
        val body = javaClass.getResource("/eschools/time_activities_2026.json")!!.readText()
        val cal = EschoolsParser.calendar(body)!!
        val builtIn = by.semya.domashka.core.diary.SchoolCalendar.Y2026
        assertEquals(2026, cal.schoolYear)
        assertEquals(builtIn.quarters.map { it.from to it.to }, cal.quarters.map { it.from to it.to })
        assertEquals(builtIn.holidays.map { it.from to it.to }, cal.holidays.map { it.from to it.to })
        assertEquals(listOf("1-я четверть", "2-я четверть", "3-я четверть", "4-я четверть"), cal.quarters.map { it.name })
        assertNull(EschoolsParser.calendar("[]"))
    }

    @Test fun tokenAndLoginData() {
        assertEquals("abc", EschoolsParser.authToken("""{"auth_token":"abc","x":1}"""))
        assertEquals("7" to "42", EschoolsParser.loginData("""{"profile_id":7,"schools":[{"id":42}]}"""))
        try { EschoolsParser.loginData("""{"profile_id":7,"schools":[]}"""); fail() } catch (e: EschoolsException) {
            assertEquals(EschoolsException.Kind.NOT_LINKED, e.kind)
        }
    }

    @Test fun responseCookiesAndLocation() {
        val r = EschoolsResponse(302, mapOf("set-cookie" to listOf("cvrf_id=x1; Path=/; HttpOnly", "a=b"), "location" to listOf("/cb?data=1")), "")
        assertEquals("/cb?data=1", r.location)
        assertEquals("cvrf_id=x1; a=b", EschoolsCookies().add(r).header())
    }

    // Форма живых ответов 28.10.2026 (журнал с телефона), номера и имена заменены
    @Test fun lessonDetailsTeachersAndAttachments() {
        val body = """[{"day_of_week":2,"date":1793048400000,"slots":[{"lesson_uuid":"L2","lesson_template_id":"x","subject_id":"S2",
            "subject_title":"Английский язык","teacher_id":"T2","type":null,"number":2,"topic":"Present Perfect","homework":"упр. 2,3, стр. 26-27",
            "message":"Принести тетрадь","start_time":"08:55:00","has_attachments_or_links":true,"homework_source_id":"h",
            "lesson_mark":{"uuid":"m","summary":null,"type":null,"mark":"9","kind":"SINGLE","comment":"устно","author":"T2"},"substitution":null},
            {"lesson_uuid":"L4","subject_id":"S4","subject_title":"Химия","teacher_id":"T4","number":4,"topic":null,"homework":null,"message":"",
            "start_time":"11:05:00","has_attachments_or_links":false,"lesson_mark":null}]}]"""
        val lessons = EschoolsParser.lessons(body)
        val en = lessons.first()
        assertEquals("Принести тетрадь", en.message)
        assertEquals("устно", en.markComment)
        assertEquals("T2", en.teacherId)
        assertEquals(true, en.hasAttachments)
        assertEquals(null, lessons[1].message)
        val teachers = EschoolsParser.teachers(
            """[{"id":"g","partition_type":"GROUP","type":"SUBJECT","subject_title":"Английский язык","level_of_study":"Базовый",
            "teacher_id":"T2","teacher":"Иванова Анна Борисовна","group_id":"g1","group_name":"1-я подгруппа"}]""",
        )
        val drafts = EschoolsParser.toDrafts(lessons, teachers)
        assertEquals("Иванова Анна Борисовна", drafts[0].teacher)
        assertEquals("Present Perfect", drafts[0].topic)
        assertEquals("L2", drafts[0].lessonId)
        assertEquals(true, drafts[0].hasAttachments)
        assertEquals(null, drafts[1].teacher)
        assertEquals(emptyMap<String, String>(), EschoolsParser.teachers("не json"))

        val att = EschoolsParser.attachments(
            """{"attachments":[{"name":"8 классы.docx","size":589707,"link":"https://objectsstore.e-schools.by/journal/a/b?X-Amz-Expires=10","author":"T2"}],
            "links":[{"url":"https://example.org/x","title":"Видео"}]}""",
        )
        assertEquals(2, att.size)
        assertEquals("8 классы.docx", att[0].name)
        assertEquals(589707L, att[0].size)
        assertEquals(false, att[0].isLink)
        assertEquals("Видео", att[1].name)
        assertEquals(true, att[1].isLink)
    }

    // Форма живых ответов timetables/whole и premises (28.10.2026), номера заменены
    @Test fun endTimeAndRoomFromClassTimetable() {
        val rooms = EschoolsParser.rooms(
            """[{"uuid":"R1","audience_number":"101","hull":"Г","audience_name":"2 \"В\""},
            {"uuid":"R2","audience_number":"305","hull":null},{"uuid":"R3","audience_number":"306"}]""",
        )
        assertEquals("каб. 101, корпус Г", rooms["R1"])
        assertEquals("каб. 305", rooms["R2"])
        val tt = """[{"period":"SECOND_HALF_YEAR","days_of_week":[]},{"period":"FIRST_HALF_YEAR","class_level":8,"days_of_week":[{"day_of_week":2,"timetable_slots":[
            {"time_of_bells":{"number":1,"start_time":"08:00:00","end_time":"08:45:00"},"slots":[{"summary":"Биология","number":1,"room_id":"R1","lesson_template_id":"TB"}]},
            {"time_of_bells":{"number":2,"start_time":"08:55:00","end_time":"09:40:00"},"slots":[
              {"summary":"Информатика","number":2,"room_id":"R2","lesson_template_id":"TI1"},{"summary":"Информатика","number":2,"room_id":"R3","lesson_template_id":"TI2"}]}]}]}]"""
        val t = EschoolsParser.timetable(tt, "2026-10-27", rooms)
        val lessons = listOf(
            EschoolsLesson("2026-10-27", 1, "08:00", "Биология", null, null, null, templateId = "TB"),
            EschoolsLesson("2026-10-27", 2, "08:55", "Информатика", null, null, null, templateId = "TI2"),
            EschoolsLesson("2026-10-27", 2, "08:55", "Информатика", null, null, null, templateId = "чужой"),
        )
        val d = EschoolsParser.toDrafts(lessons, timetable = t)
        assertEquals("08:45", d[0].endTime)
        assertEquals("каб. 101, корпус Г", d[0].room)
        // Подгруппа — свой кабинет по lesson_template_id
        assertEquals("каб. 306", d[1].room)
        // Шаблон не нашёлся — конец по (день, №), кабинет у подгрупп разный — не указывается
        assertEquals("09:40", d[2].endTime)
        assertNull(d[2].room)
        assertEquals(EschoolsTimetable(), EschoolsParser.timetable("не json", "2026-10-27", rooms))
    }

    // 16.11.2026, скриншот: «08:00–10:45 Биология», «11:05–08:45 Химия» — шаблон урока один на предмет на всю неделю,
    // конец брался из другого дня
    @Test fun endTimeNotFromAnotherDayOfSameTemplate() {
        val tt = """[{"period":"FIRST_HALF_YEAR","days_of_week":[
            {"day_of_week":1,"timetable_slots":[
              {"time_of_bells":{"number":1,"start_time":"08:00:00","end_time":"08:45:00"},"slots":[{"number":1,"lesson_template_id":"BIO"}]},
              {"time_of_bells":{"number":4,"start_time":"11:05:00","end_time":"11:50:00"},"slots":[{"number":4,"lesson_template_id":"CHEM"}]}]},
            {"day_of_week":3,"timetable_slots":[
              {"time_of_bells":{"number":1,"start_time":"08:00:00","end_time":"08:45:00"},"slots":[{"number":1,"lesson_template_id":"CHEM"}]},
              {"time_of_bells":{"number":3,"start_time":"10:00:00","end_time":"10:45:00"},"slots":[{"number":3,"lesson_template_id":"BIO"}]}]}]}]"""
        val t = EschoolsParser.timetable(tt, "2026-11-16", emptyMap())
        val d = EschoolsParser.toDrafts(
            listOf(
                EschoolsLesson("2026-11-16", 1, "08:00", "Биология", null, null, null, templateId = "BIO"),
                EschoolsLesson("2026-11-16", 4, "11:05", "Химия", null, null, null, templateId = "CHEM"),
                EschoolsLesson("2026-11-18", 3, "10:00", "Биология", null, null, null, templateId = "BIO"),
            ),
            timetable = t,
        )
        assertEquals("08:45", d[0].endTime)
        assertEquals("11:50", d[1].endTime)
        assertEquals("10:45", d[2].endTime)
    }
}
