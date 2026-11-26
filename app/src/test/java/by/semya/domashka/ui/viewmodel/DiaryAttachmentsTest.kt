package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.core.diary.DiaryMergeResult
import by.semya.domashka.core.eschools.EschoolsAttachment
import by.semya.domashka.core.eschools.EschoolsException
import by.semya.domashka.core.eschools.SchoolsSync
import by.semya.domashka.core.eschools.SchoolsSyncResult
import by.semya.domashka.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Файлы урока из e-schools (задача 2026-10-28-domashka-eschools-polnota): перечень и открытие по свежей ссылке. */
class DiaryAttachmentsTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val store = FakeDiaryStore()

    private class Sync : SchoolsSync {
        var calls = 0
        var fail: EschoolsException? = null
        override suspend fun syncWeek(pupilId: String, anyDayIso: String) = SchoolsSyncResult(0, DiaryMergeResult(0, 0, 0))
        override suspend fun lessonAttachments(pupilId: String, lessonId: String): List<EschoolsAttachment> {
            fail?.let { throw it }
            calls++
            return listOf(EschoolsAttachment("8 классы.docx", 589707, "https://objectsstore.e-schools.by/x?n=$calls"))
        }
    }

    private val sync = Sync()
    private val opened = mutableListOf<EschoolsAttachment>()

    private fun vm() = DiaryViewModel(
        SavedStateHandle(), store, FakeDiaryParser(), FakeSpeechInput(), io = main.dispatcher, today = { "2026-10-26" },
        pupils = FakePupilStore(), sync = sync, opener = AttachmentOpener { opened += it },
    )

    @Test
    fun perechen_i_otkrytie_so_svezhey_ssylkoy() {
        store.entries += diaryEntry("a", "2026-10-27").copy(lessonId = "L2", hasAttachments = true)
        store.entries += diaryEntry("b", "2026-10-27").copy(lessonId = "L3", hasAttachments = false)
        val vm = vm()
        assertTrue(vm.canOpenAttachments(vm.state.value.entries.first { it.id == "a" }))
        assertFalse(vm.canOpenAttachments(vm.state.value.entries.first { it.id == "b" }))
        vm.openCard("a")
        vm.loadAttachments("a")
        assertEquals(listOf("8 классы.docx"), vm.state.value.attachments!!.map { it.name })
        vm.openAttachment("a", "8 классы.docx")
        // Ссылка взята заново (второй запрос), а не из перечня
        assertEquals("https://objectsstore.e-schools.by/x?n=2", opened.single().link)
        assertFalse(vm.state.value.attachmentsLoading)
    }

    @Test
    fun oshibka_e_schools_tekstom_na_ekrane() {
        store.entries += diaryEntry("a", "2026-10-27").copy(lessonId = "L2", hasAttachments = true)
        sync.fail = EschoolsException(EschoolsException.Kind.NETWORK, "schools.by не ответил вовремя. Попробуйте ещё раз.")
        val vm = vm()
        vm.loadAttachments("a")
        assertEquals(UiText.Raw("schools.by не ответил вовремя. Попробуйте ещё раз."), vm.state.value.error?.message)
        assertFalse(vm.state.value.attachmentsLoading)
    }
}
