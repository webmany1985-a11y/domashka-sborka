package by.semya.domashka.core.eschools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EschoolsSectionsTest {
    @Test fun pathsSortedIntoSections() {
        assertEquals(EschoolsSections.Kind.FINAL, EschoolsSections.kindOf("/education/diary/schools/\${}/classes/\${}/students/\${}/final/whole"))
        assertEquals(EschoolsSections.Kind.SUBJECTS, EschoolsSections.kindOf("/education/diary/schools/\${}/students/\${}/classes/\${}/subjects"))
        assertEquals(EschoolsSections.Kind.MEALS, EschoolsSections.kindOf("/meals/diary/students/\${}/payments/details"))
        assertEquals(EschoolsSections.Kind.PAYMENTS, EschoolsSections.kindOf("/library/diary/students/\${}/payments/billing"))
        assertEquals(EschoolsSections.Kind.SUPPLEMENTARY, EschoolsSections.kindOf("/section/diary-supplementary/students/\${}/sections"))
        assertNull(EschoolsSections.kindOf("/education/diary/schools/\${}/classes/\${}/timetables/whole"))
        assertNull(EschoolsSections.kindOf("/admin/auth/login/student"))
        val ids = EschoolsSiteScan.Ids(school = "S", clazz = "C", student = "P")
        val u = EschoolsSections.urls(listOf("/education/diary/schools/\${}/classes/\${}/students/\${}/final/whole"), ids)
        assertEquals(listOf(EschoolsSections.Kind.FINAL to "https://diary.e-schools.by/api/v1/education/diary/schools/S/classes/C/students/P/final/whole"), u)
    }

    @Test fun rowsReadableWithoutIds() {
        val body = """[{"subject_id":"a1b2c3d4-0000-1111-2222-333344445555","subject_title":"Математика","teacher":"Иванова А. А.",
            |"period":"FIRST_QUARTER","mark":9,"dt_update":"2026-10-01","passed":true}]""".trimMargin()
        val r = JsonRows.rows(body)
        assertEquals(JsonRows.Row(0, "Математика", null), r[0])
        assertTrue(r.contains(JsonRows.Row(1, "Учитель", "Иванова А. А.")))
        assertTrue(r.contains(JsonRows.Row(1, "Период", "1-я четверть")))
        assertTrue(r.contains(JsonRows.Row(1, "Отметка", "9")))
        assertTrue(r.contains(JsonRows.Row(1, "Passed", "да")))
        assertFalse(r.any { it.value?.contains("a1b2") == true || it.label.contains("Dt") })
        assertFalse(EschoolsSections.meaningful("[]"))
        assertFalse(EschoolsSections.meaningful("""{"items":[],"total":null}"""))
        assertTrue(EschoolsSections.meaningful(body))
        val saved = EschoolsSections.Saved(5, listOf(EschoolsSections.Part(EschoolsSections.Kind.MEALS, "meals", "[]")))
        assertEquals(saved, EschoolsSections.decode(EschoolsSections.encode(saved)))
    }

    @Test fun finalMarksTableBySubjectName() {
        val subjects = """[{"id":"s1","partition_type":"CLASS","type":"SUBJECT","subject_title":"Физика","level_of_study":"Базовый","teacher":"Н. В. О.","group_name":null},
            |{"id":"s2","subject_title":"Трудовое обучение","teacher":"В. Е. В.","group_name":"1-я подгруппа"},
            |{"id":"s3","subject_title":"Трудовое обучение","teacher":"М. И. А.","group_name":"2-я подгруппа"}]""".trimMargin()
        val fin = """{"marks":{"s1":{"FIRST_QUARTER":{"uuid":"x","summary":null,"subject_id":"s1","type":"FIRST_QUARTER","mark":"9","kind":"SINGLE"}},
            |"s3":{"FIRST_QUARTER":{"mark":"10"}},"zz":{"FIRST_QUARTER":{"mark":"5"}}}}""".trimMargin()
        val rows = EschoolsSections.finalRows(fin, subjects)
        assertEquals(listOf("Трудовое обучение", "Физика"), rows.map { it.subject })
        assertEquals(mapOf("FIRST_QUARTER" to "10"), rows[0].marks)
        assertEquals(mapOf("FIRST_QUARTER" to "9"), rows[1].marks)
        assertEquals("2-я подгруппа", EschoolsSections.subjects(subjects)[2].group)
    }
}
