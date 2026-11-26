package by.semya.domashka.ui.viewmodel

import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.AiPresets
import by.semya.domashka.core.ai.AiProtocol
import by.semya.domashka.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SettingsViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val settings = FakeSettings()
    private val secrets = FakeSecrets()
    private val vault = fakeVault()

    private fun vm() = SettingsViewModel(settings, secrets, vault, main.dispatcher)

    // открывается с текущими настройками и признаками сохранённых секретов, сами секреты не показываются
    @Test
    fun otkryvaetsya_s_tekuschimi_nastroykami_i_priznakami_sohranennyh_sekretov() {
        secrets.apiKey = "sk-секрет"
        secrets.github = "ghp_секрет"
        val s = vm().state.value
        assertTrue(s.loaded)
        assertEquals("Иван", s.childName)
        assertEquals(AiPresets.OPENROUTER.title, s.serviceTitle)
        assertTrue(s.apiKeySaved)
        assertTrue(s.githubSaved)
        assertEquals("", s.apiKeyInput)
        assertEquals("", s.githubInput)
    }

    // сохранение переносит правки в настройки, а ключ и токен - в хранилище секретов
    @Test
    fun sohranenie_perenosit_pravki_v_nastroyki_a_klyuch_i() {
        val vm = vm()
        vm.onChildName("  Миша ")
        vm.onDefaultLanguage(Language.BE)
        vm.onChatModel("openrouter/free")
        vm.onApiKey(" sk-новый ")
        vm.onGithubToken("ghp_новый")
        vm.save()

        val saved = settings.settings.value
        assertEquals("Миша", saved.childName)
        assertEquals(Language.BE, saved.defaultLanguage)
        assertEquals("openrouter/free", saved.chatModel)
        assertEquals("sk-новый", secrets.apiKey)
        assertEquals("ghp_новый", secrets.github)
        val s = vm.state.value
        assertEquals(UiText.Res(R.string.settings_saved), s.message)
        assertTrue(s.apiKeySaved)
        assertEquals("", s.apiKeyInput)
    }

    // пустое поле ключа не стирает сохранённый ключ
    @Test
    fun pustoe_pole_klyucha_ne_stiraet_sohranennyy_klyuch() {
        secrets.apiKey = "sk-старый"
        val vm = vm()
        vm.save()
        assertEquals("sk-старый", secrets.apiKey)
    }

    // выбор службы подставляет адрес, протокол и модели набора
    @Test
    fun vybor_sluzhby_podstavlyaet_adres_protokol_i_modeli_nabora() {
        val vm = vm()
        vm.onService(AiPresets.ANTHROPIC.title)
        assertEquals(AiPresets.ANTHROPIC.chatModel, vm.state.value.chatModel)
        vm.save()
        val saved = settings.settings.value
        assertEquals(AiPresets.ANTHROPIC.baseUrl, saved.baseUrl)
        assertEquals(AiProtocol.ANTHROPIC, saved.protocol)
        assertEquals(AiPresets.ANTHROPIC.title, saved.serviceTitle)
    }

    // шифрованное хранилище не открылось - об этом сказано прямо, ключ не теряется молча
    @Test
    fun shifrovannoe_hranilische_ne_otkrylos_ob_etom_skazano_pryamo() {
        secrets.storageOpen = false
        val vm = vm()
        assertFalse(vm.state.value.encryptionWorks)
        vm.onApiKey("sk-что-то")
        vm.save()
        assertEquals(UiText.Res(R.string.settings_secret_failed), vm.state.value.message)
        assertTrue(vm.state.value.messageIsError)
        assertEquals("sk-что-то", vm.state.value.apiKeyInput)
    }

    // пустая модель не сохраняется
    @Test
    fun pustaya_model_ne_sohranyaetsya() {
        val vm = vm()
        vm.onVisionModel(" ")
        vm.save()
        assertEquals(UiText.Res(R.string.settings_models_empty), vm.state.value.message)
        assertEquals(AiPresets.DEFAULT.visionModel, settings.settings.value.visionModel)
    }

    // удаление ключа и токена
    @Test
    fun udalenie_klyucha_i_tokena() {
        secrets.apiKey = "k"
        secrets.github = "t"
        val vm = vm()
        vm.clearApiKey()
        vm.clearGithubToken()
        assertFalse(vm.state.value.apiKeySaved)
        assertFalse(vm.state.value.githubSaved)
    }

    // смена ПИН - проверки и сохранение хэша
    @Test
    fun smena_pin_proverki_i_sohranenie_hesha() {
        val vm = vm()
        vm.onNewPin("12")
        vm.changePin()
        assertEquals(UiText.Res(R.string.pin_length), vm.state.value.message)

        vm.onNewPin("1234")
        vm.onNewPinRepeat("1235")
        vm.changePin()
        assertEquals(UiText.Res(R.string.pin_mismatch_change), vm.state.value.message)
        assertEquals(null, settings.settings.value.pinHash)

        vm.onNewPinRepeat("1234")
        vm.changePin()
        assertEquals(UiText.Res(R.string.pin_changed), vm.state.value.message)
        assertNotNull(settings.settings.value.pinHash)
        assertTrue(vault.verify("1234", settings.settings.value.pinHash!!))
        assertEquals("", vm.state.value.newPin)
    }
}
