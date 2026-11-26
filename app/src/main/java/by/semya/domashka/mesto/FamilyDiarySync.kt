package by.semya.domashka.mesto

import android.content.Context
import by.semya.domashka.AppContainer
import by.semya.domashka.core.diary.FamilyDiary
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Общий дневник родителя и ребёнка (сборка 57): обмен заданиями через репозиторий семьи «Где дети»
 * ([FamilyDiary]). Без фоновой работы (указание пользователя 22.10.2026): обмен — когда приложение открыли и
 * когда его свернули. Нужны роль телефона («Отслеживание» → «Родителя» / «Ребёнка») и ключ репозитория — те же,
 * что для места ребёнка; без них обмена нет и ничего не ломается.
 */
object FamilyDiarySync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = AtomicBoolean(false)

    fun run(context: Context, container: AppContainer) {
        if (!busy.compareAndSet(false, true)) return
        scope.launch {
            try { exchange(context, container) } catch (e: Exception) { log(container, "Общий дневник: сбой — ${e.message}", true) } finally { busy.set(false) }
        }
    }

    private suspend fun exchange(context: Context, container: AppContainer) {
        val s = container.settingsStore.settings.value
        val role = s.mestoRole
        if (role.isEmpty()) return
        val repo = MestoHub.repo(context, s) ?: return
        val all = container.pupilStore.pupils.value
        // Телефон ребёнка — только его дневник (имя из «Отслеживания»), если имя задано и такой ученик есть
        val pupils = if (role == by.semya.domashka.core.settings.Settings.MESTO_CHILD && s.mestoChild.isNotBlank()) {
            all.filter { it.name.trim().equals(s.mestoChild.trim(), ignoreCase = true) }.ifEmpty { all }
        } else all
        val today = LocalDate.now().toString()
        var merged = 0
        for (p in pupils) {
            val store = container.pupilData.diary(p.id)
            // Сначала забрать чужое (новое ложится в дневник), затем отдать своё — уже вместе с полученным
            val theirs = FamilyDiary.parse(repo.getText(FamilyDiary.path(p.name, FamilyDiary.other(role))))
            merged += FamilyDiary.mergeInto(store, theirs)
            repo.putText(FamilyDiary.path(p.name, role), FamilyDiary.share(store.load(), today, System.currentTimeMillis()), "дневник: ${p.name}")
        }
        if (merged > 0) log(container, "Общий дневник: с другого телефона пришло заданий — $merged", false)
    }

    private fun log(container: AppContainer, text: String, error: Boolean) {
        runCatching {
            container.journal.record(
                JournalEntry(
                    id = UUID.randomUUID().toString(), at = System.currentTimeMillis(),
                    kind = if (error) JournalKind.ERROR else JournalKind.LESSON_EVENT, operation = "Общий дневник",
                    request = "", response = if (error) null else text, error = if (error) text else null,
                ),
            )
        }
    }
}
