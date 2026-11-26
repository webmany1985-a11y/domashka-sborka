package by.semya.domashka.ui.viewmodel

import by.semya.domashka.R
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ParentPinViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val vault = fakeVault()

    private val guard = PinAttemptGuard()
    private fun now() = main.dispatcher.scheduler.currentTime

    private fun vm(settings: FakeSettings) =
        ParentPinViewModel(settings, vault, main.dispatcher, guard, ::now)

    // первый вход - задать ПИН дважды, он сохраняется хэшем, а не открытым текстом
    @Test
    fun pervyy_vhod_zadat_pin_dvazhdy_on_sohranyaetsya_heshem() {
        val settings = FakeSettings()
        val vm = vm(settings)
        assertEquals(PinMode.SET, vm.state.value.mode)

        vm.onInput("1234")
        assertEquals(PinMode.CONFIRM, vm.state.value.mode)
        assertEquals("", vm.state.value.pin)

        vm.onInput("1234")
        assertTrue(vm.state.value.unlocked)
        val stored = settings.settings.value.pinHash
        assertNotNull(stored)
        assertFalse(stored!!.contains("1234") && !stored.contains("h("))
        assertTrue(vault.verify("1234", stored))
    }

    // повтор не совпал - сообщение и ввод с начала, ПИН не сохраняется
    @Test
    fun povtor_ne_sovpal_soobschenie_i_vvod_s_nachala() {
        val settings = FakeSettings()
        val vm = vm(settings)
        vm.onInput("1234")
        vm.onInput("4321")

        val s = vm.state.value
        assertEquals(PinMode.SET, s.mode)
        assertEquals(UiText.Res(R.string.pin_mismatch), s.error)
        assertFalse(s.unlocked)
        assertNull(settings.settings.value.pinHash)
    }

    // верный ПИН открывает раздел
    @Test
    fun vernyy_pin_otkryvaet_razdel() {
        val settings = FakeSettings(Settings(pinHash = vault.create("2468")))
        val vm = vm(settings)
        assertEquals(PinMode.ENTER, vm.state.value.mode)
        vm.onInput("2468")
        assertTrue(vm.state.value.unlocked)
        assertNull(vm.state.value.error)
    }

    // неверный ПИН - сообщение, поле очищено, раздел закрыт
    @Test
    fun nevernyy_pin_soobschenie_pole_ochischeno_razdel_zakryt() {
        val settings = FakeSettings(Settings(pinHash = vault.create("2468")))
        val vm = vm(settings)
        vm.onInput("1111")
        val s = vm.state.value
        assertFalse(s.unlocked)
        assertEquals(UiText.Res(R.string.pin_wrong), s.error)
        assertEquals("", s.pin)

        // После ошибки можно ввести верный
        vm.onInput("2468")
        assertTrue(vm.state.value.unlocked)
    }

    // ввод фильтрует не цифры и обрезает до четырёх
    @Test
    fun vvod_filtruet_ne_cifry_i_obrezaet_do_chetyreh() {
        val vm = vm(FakeSettings(Settings(pinHash = vault.create("2468"))))
        vm.onInput("2a4")
        assertEquals("24", vm.state.value.pin)
        assertFalse(vm.state.value.unlocked)
    }

    // хранилище без двоеточия или повреждённое - вход закрыт, без падения
    @Test
    fun hranilische_bez_dvoetochiya_ili_povrezhdennoe_vhod_zakryt_bez() {
        assertFalse(vault.verify("1234", "мусор"))
        assertFalse(vault.verify("1234", ":h(|1234)"))
    }

    // После 5 неверных подряд — пауза 30 с, верный ПИН в паузу не принимается, потом вторая пауза дольше
    @Test
    fun pin_locks_after_five_failures_and_pause_grows() {
        val vm = vm(FakeSettings(Settings(pinHash = vault.create("2468"))))
        repeat(5) { vm.onInput("1111") }
        assertEquals(30, vm.state.value.lockedSeconds)

        vm.onInput("2468")
        assertFalse(vm.state.value.unlocked)

        main.dispatcher.scheduler.advanceTimeBy(31_000)
        assertEquals(0, vm.state.value.lockedSeconds)

        repeat(5) { vm.onInput("1111") }
        assertEquals(60, vm.state.value.lockedSeconds)
    }

    // Пауза переживает выход с экрана и возврат (новая ViewModel, тот же счётчик)
    @Test
    fun pin_lock_survives_new_viewmodel_and_success_resets_counter() {
        val settings = FakeSettings(Settings(pinHash = vault.create("2468")))
        val first = vm(settings)
        repeat(5) { first.onInput("1111") }

        val second = vm(settings)
        assertEquals(30, second.state.value.lockedSeconds)

        main.dispatcher.scheduler.advanceTimeBy(31_000)
        second.onInput("2468")
        assertTrue(second.state.value.unlocked)
        assertEquals(0L, guard.remainingMs(now()))
    }
}
