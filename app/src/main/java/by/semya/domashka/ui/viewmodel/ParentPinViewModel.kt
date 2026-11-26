package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** SET — первый вход, придумать ПИН; CONFIRM — повторить его; ENTER — обычный вход. */
enum class PinMode { SET, CONFIRM, ENTER }

data class PinUiState(
    val mode: PinMode,
    val pin: String = "",
    val error: UiText? = null,
    val unlocked: Boolean = false,
    /** Сколько секунд ещё нельзя вводить ПИН после серии неверных попыток; 0 — можно. */
    val lockedSeconds: Int = 0,
)

/**
 * Счётчик неверных попыток. Один на процесс, поэтому поворот экрана и выход
 * с экрана паузу не сбрасывают (перезапуск приложения сбрасывает).
 * Каждые [LIMIT] неверных подряд — пауза 30 с, дальше вдвое дольше, не больше 10 минут.
 */
class PinAttemptGuard {
    private var failures = 0
    private var lockedUntil = 0L

    fun remainingMs(now: Long): Long = (lockedUntil - now).coerceAtLeast(0)

    fun onFailure(now: Long) {
        failures++
        if (failures % LIMIT == 0) {
            val step = failures / LIMIT - 1
            lockedUntil = now + minOf(BASE_PAUSE_MS shl step.coerceAtMost(10), MAX_PAUSE_MS)
        }
    }

    fun onSuccess() {
        failures = 0
        lockedUntil = 0
    }

    companion object {
        const val LIMIT = 5
        const val BASE_PAUSE_MS = 30_000L
        const val MAX_PAUSE_MS = 600_000L
        val shared = PinAttemptGuard()
    }
}

class ParentPinViewModel(
    private val settings: SettingsSource,
    private val vault: PinVault,
    private val io: CoroutineDispatcher = Dispatchers.Default,
    private val guard: PinAttemptGuard = PinAttemptGuard.shared,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _state = MutableStateFlow(
        PinUiState(if (settings.settings.value.pinHash == null) PinMode.SET else PinMode.ENTER),
    )
    val state: StateFlow<PinUiState> = _state

    private var firstPin = ""
    private var busy = false
    private var ticker: Job? = null

    init {
        startTicker()
    }

    private fun startTicker() {
        if (guard.remainingMs(clock()) <= 0) return
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (true) {
                val left = guard.remainingMs(clock())
                _state.update { it.copy(lockedSeconds = ((left + 999) / 1000).toInt(), pin = if (left > 0) "" else it.pin) }
                if (left <= 0) break
                delay(1000)
            }
        }
    }

    /** Поле ввода изменилось; на четвёртой цифре ПИН проверяется сам. */
    fun onInput(value: String) {
        if (busy || _state.value.lockedSeconds > 0) return
        val digits = value.filter(Char::isDigit).take(PIN_LENGTH)
        _state.update { it.copy(pin = digits, error = null) }
        if (digits.length == PIN_LENGTH) submit(digits)
    }

    private fun submit(pin: String) {
        busy = true
        viewModelScope.launch {
            try {
                when (_state.value.mode) {
                    PinMode.ENTER -> {
                        val stored = settings.settings.value.pinHash
                        val ok = stored != null && withContext(io) { vault.verify(pin, stored) }
                        if (ok) guard.onSuccess() else guard.onFailure(clock())
                        _state.update {
                            if (ok) it.copy(unlocked = true)
                            else it.copy(pin = "", error = UiText.Res(R.string.pin_wrong))
                        }
                        if (!ok) startTicker()
                    }
                    PinMode.SET -> {
                        firstPin = pin
                        _state.update { it.copy(mode = PinMode.CONFIRM, pin = "") }
                    }
                    PinMode.CONFIRM -> {
                        if (pin == firstPin) {
                            val stored = withContext(io) { vault.create(pin) }
                            withContext(io) { settings.update { it.copy(pinHash = stored) } }
                            _state.update { it.copy(unlocked = true) }
                        } else {
                            firstPin = ""
                            _state.update {
                                it.copy(mode = PinMode.SET, pin = "", error = UiText.Res(R.string.pin_mismatch))
                            }
                        }
                    }
                }
            } finally {
                busy = false
            }
        }
    }

    companion object {
        const val PIN_LENGTH = 4
    }
}
