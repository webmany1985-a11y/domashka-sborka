package by.semya.domashka.auto

import by.semya.domashka.core.auto.DiaryChanges
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Что нового нашло обновление при запуске — для карточки в дневнике. */
data class AutoChange(val pupilName: String, val change: DiaryChanges.Change)

data class AutoSyncState(
    val running: Boolean = false,
    /** Когда закончилось последнее обновление (мс); null — ещё не было. По нему дневник перечитывается. */
    val finishedAt: Long? = null,
    val changes: List<AutoChange> = emptyList(),
)

/**
 * Обновление при открытии приложения (указание пользователя 22.10.2026: без фоновой работы, при загрузке;
 * учебники — по любой сети). Не чаще раза в [minIntervalMs]: открытие после короткой паузы не дёргает
 * schools.by заново. Новые задания и отметки копятся в [state] до закрытия карточки.
 */
class AutoSyncRunner(
    private val scope: CoroutineScope,
    private val make: (ChangeNotifier) -> AutoSync,
    private val clock: () -> Long = System::currentTimeMillis,
    private val minIntervalMs: Long = 30 * 60 * 1000L,
) {
    private val _state = MutableStateFlow(AutoSyncState())
    val state: StateFlow<AutoSyncState> = _state

    private val auto: AutoSync by lazy {
        make(ChangeNotifier { pupil, found ->
            _state.update { s -> s.copy(changes = s.changes + found.map { AutoChange(pupil.name, it) }) }
        })
    }

    /** Запустить, если не идёт и с прошлого раза прошло не меньше [minIntervalMs]. */
    fun runIfStale() {
        val s = _state.value
        if (s.running) return
        val last = s.finishedAt
        if (last != null && clock() - last < minIntervalMs) return
        _state.update { it.copy(running = true) }
        scope.launch {
            try {
                auto.run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Сбой каждого ученика AutoSync пишет в журнал сам
            } finally {
                _state.update { it.copy(running = false, finishedAt = clock()) }
            }
        }
    }

    fun dismissChanges() = _state.update { it.copy(changes = emptyList()) }
}
