package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.ai.AiException
import by.semya.domashka.core.ai.AiPresets
import by.semya.domashka.core.ai.AiTask
import by.semya.domashka.core.ai.CatalogSnapshot
import by.semya.domashka.core.ai.ModelCatalogSource
import by.semya.domashka.core.ai.ModelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Критерии 1 и 2: перечень всех моделей в настройках, выбор платной модели отдельно для фото и разговора. */
class SettingsCatalogTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val settings = FakeSettings()
    private val secrets = FakeSecrets()

    private val models = listOf(
        ModelInfo("anthropic/claude-haiku-5.5", "Anthropic: Claude Haiku 5.5", false, 0.1, 0.5, true, true),
        ModelInfo("vendor/text-only", "Vendor: Text", false, 1.0, 2.0, false, true),
        ModelInfo("google/gemma-4-31b-it:free", "Google: Gemma 4 31B (free)", true, 0.0, 0.0, true, true),
    )

    private class FakeCatalog(var disk: CatalogSnapshot? = null, var fail: Throwable? = null, val net: CatalogSnapshot) : ModelCatalogSource {
        var loads = 0
        var forced = 0
        override suspend fun cached() = disk
        override suspend fun load(force: Boolean): CatalogSnapshot {
            if (!force) disk?.let { return it }
            loads++
            if (force) forced++
            fail?.let { throw it }
            disk = net
            return net
        }
    }

    private fun vm(c: FakeCatalog) = SettingsViewModel(settings, secrets, fakeVault(), main.dispatcher, null, null, c)

    // кнопка «Загрузить все модели» открывает перечень и грузит его из сети
    @Test
    fun knopka_gruzit_perechen_i_otkryvaet_okno() {
        val c = FakeCatalog(net = CatalogSnapshot(5, models))
        val vm = vm(c)
        vm.openCatalog()
        val s = vm.state.value
        assertTrue(s.pickerOpen)
        assertEquals(models, s.catalogModels)
        assertFalse(s.catalogLoading)
        assertNull(s.catalogError)
        assertEquals(1, c.loads)
    }

    // загруженный раньше перечень берётся с диска: сеть при открытии не трогается
    @Test
    fun zagruzhennyy_ranee_perechen_ne_gruzitsya_zanovo() {
        val c = FakeCatalog(disk = CatalogSnapshot(5, models), net = CatalogSnapshot(6, emptyList()))
        val vm = vm(c)
        assertEquals(models, vm.state.value.catalogModels) // подхвачен при создании
        vm.openCatalog()
        assertEquals(0, c.loads)
        vm.refreshCatalog()
        assertEquals(1, c.forced)
    }

    // платная модель выбирается отдельно для фото и для разговора и сохраняется в настройках
    @Test
    fun platnaya_model_vybiraetsya_otdelno_dlya_foto_i_razgovora() {
        val vm = vm(FakeCatalog(disk = CatalogSnapshot(5, models), net = CatalogSnapshot(5, models)))
        vm.pickModel(AiTask.VISION, "anthropic/claude-haiku-5.5")
        vm.pickModel(AiTask.CHAT, "vendor/text-only")
        secrets.apiKey = "sk-test"
        vm.save()
        val saved = settings.settings.value
        assertEquals("anthropic/claude-haiku-5.5", saved.visionModel)
        assertEquals("vendor/text-only", saved.chatModel)
        // выбор не привязан к списку «бесплатных»: ни одна из двух не бесплатна
        assertFalse(AiPresets.isOpenRouterFree(saved.visionModel))
        assertFalse(AiPresets.isOpenRouterFree(saved.chatModel))
    }

    // ошибка загрузки показана текстом, прежний перечень остаётся
    @Test
    fun oshibka_zagruzki_tekstom_perechen_ostayetsya() {
        val c = FakeCatalog(disk = CatalogSnapshot(5, models), net = CatalogSnapshot(5, models))
        val vm = vm(c)
        c.fail = AiException(AiException.Kind.NETWORK, "Нет интернета. Проверьте подключение и попробуйте ещё раз.")
        vm.refreshCatalog()
        val s = vm.state.value
        assertNotNull(s.catalogError)
        assertEquals(models, s.catalogModels)
        assertFalse(s.catalogLoading)
    }

    // без перечня в сборке кнопка не падает
    @Test
    fun bez_perechnya_oshibka_a_ne_padenie() {
        val vm = SettingsViewModel(settings, secrets, fakeVault(), main.dispatcher)
        vm.openCatalog()
        assertNotNull(vm.state.value.catalogError)
    }
}
