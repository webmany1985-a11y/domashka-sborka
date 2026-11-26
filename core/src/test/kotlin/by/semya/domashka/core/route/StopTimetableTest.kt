package by.semya.domashka.core.route

import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** Карточка остановки «Студенческая деревня» (yandex.by/maps/157/minsk/stops/stop__10044948/?tab=timetable, 13.11.2026). */
class StopTimetableTest {
    private val page = StopTimetableTest::class.java.getResourceAsStream("/route/stop-studencheskaya-derevnya-2026-11-13.json")!!
        .use { String(it.readBytes(), Charsets.UTF_8) }

    @Test fun routeTimesFromRealPage() {
        assertEquals(listOf("05:22", "06:02", "06:32"), StopTimetable.parseData(page, "323", "Атолино").map { it.time })
        assertEquals(1794543660L, StopTimetable.parseData(page, "1130тк", null).first().at)
        // Нет такого маршрута / не JSON — пусто, без падения
        assertEquals(emptyList<Departure>(), StopTimetable.parseData(page, "413", null))
        assertEquals(emptyList<Departure>(), StopTimetable.parseData("не json", "323", null))
        assertEquals(emptyList<Departure>(), StopTimetable.parseData(null, "323", null))
    }

    /** 84: четыре нити в одну сторону («из парка № 5», «из парка № 1»…) — все сводятся в одно расписание по времени. */
    @Test fun threadsOfOneDirectionMerged() {
        val t = StopTimetable.parseData(page, "84", "ДС Малиновка-4").map { it.time }
        assertEquals(listOf("05:39", "05:48", "05:56", "06:00", "06:11", "06:22", "06:29", "06:46"), t)
        // Направление не совпало ни с одной нитью — берутся все нити маршрута
        assertEquals(t, StopTimetable.parseData(page, "84", "Куда-то").map { it.time })
    }

    /** Ответ вкладки: массив transports глубже, каждое отправление — отдельной строкой, другая сторона отсекается. */
    @Test fun nestedResponseAndOtherSideFiltered() {
        fun row(name: String, last: String, time: String, at: Long) = """{"name":"$name","threads":[{"EssentialStops":[{"name":"$last",
            "info":{"lastStop":true}}],"BriefSchedule":{"Events":[{"Scheduled":{"value":"$at","text":"$time"}}],"Frequencies":[]}}]}"""
        val body = """{"data":{"currentTime":1,"transports":[${row("323", "Атолино", "14:35", 200)},${row("323", "Атолино", "13:49", 100)},
            ${row("323", "Минск", "13:55", 150)},${row("323", "Атолино", "14:35", 200)}]}}"""
        assertEquals(listOf(Departure("13:49", 100), Departure("14:35", 200)), StopTimetable.parseData(body, "323", "«Атолино»"))
    }

    @Test fun upcomingDropsPast() {
        val all = StopTimetable.parseData(page, "323", "Атолино")
        // Минута после первого рейса: он ушёл, остальные — нет
        val first = all.first().at
        assertEquals(listOf("06:02", "06:32"), StopTimetable.upcoming(all, first + 60, LocalTime.MIDNIGHT).map { it.time })
        assertEquals(all, StopTimetable.upcoming(all, first, LocalTime.MIDNIGHT))
        // Только часы (вёрстка): по часам телефона
        val rows = StopTimetable.parseRows("""[{"n":"323","d":"до «Атолино»","t":"13:49"},{"n":"323","d":"до «Атолино»","t":"нет отправлений"},
            {"n":"323","d":"до «Атолино»","t":"14:35"},{"n":"413","d":"до «Мариполь»","t":"13:50"}]""", "323", "Атолино")
        assertEquals(listOf("13:49", "14:35"), rows.map { it.time })
        assertEquals(listOf("14:35"), StopTimetable.upcoming(rows, 0, LocalTime.of(13, 50)).map { it.time })
        assertEquals(rows, StopTimetable.upcoming(rows, 0, LocalTime.of(13, 49)))
    }

    @Test fun timetableUrl() {
        assertEquals("https://yandex.by/maps/157/minsk/stops/stop__10044948/?tab=timetable", StopTimetable.url("stop__10044948"))
    }
}
