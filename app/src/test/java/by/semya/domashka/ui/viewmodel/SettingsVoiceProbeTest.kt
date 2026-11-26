package by.semya.domashka.ui.viewmodel

import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.LanguageSupport
import by.semya.domashka.core.ai.AiPresets
import by.semya.domashka.core.ai.AiTask
import by.semya.domashka.core.ai.ProbeCheck
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.speech.VoiceOption
import by.semya.domashka.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Критерии 1, 2 (голос) и 7 (проверка модели): логика экрана «Настройки». */
class SettingsVoiceProbeTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val settings = FakeSettings()
    private val secrets = FakeSecrets()
    private val output = VoiceSpeechOutput()
    private val probe = FakeProbe()

    private val ruVoices = listOf(VoiceOption("ru-1", "Голос 1 (женский)", false), VoiceOption("ru-2", "Голос 2, нужен интернет", true))

    private fun vm() = SettingsViewModel(settings, secrets, fakeVault(), main.dispatcher, output, probe)

    // ---- голос -----------------------------------------------------------------

    // при открытии показаны голоса телефона для русского и белорусского, выбранный берётся из настроек
    @Test
    fun otkrytie_pokazyvaet_golosa_oboih_yazykov_i_vybrannyy() {
        output.voicesByLanguage[Language.RU] = ruVoices
        settings.update { it.copy(voiceRu = "ru-2") }
        val s = vm().state.value
        assertTrue(s.voicesLoaded)
        assertEquals(ruVoices, s.voiceRu.voices)
        assertEquals("ru-2", s.voiceRu.selectedId)
        assertNull(s.voiceRu.problem)
        // белорусских голосов нет - список пуст, экран напишет об этом явно
        assertTrue(s.voiceBe.voices.isEmpty())
        assertNull(s.voiceBe.selectedId)
    }

    // выбор голоса действует сразу (без «Сохранить») и попадает в настройки; «По умолчанию» сбрасывает выбор
    @Test
    fun vybor_golosa_sohranyaetsya_srazu() {
        output.voicesByLanguage[Language.RU] = ruVoices
        val vm = vm()
        vm.onVoice(Language.RU, "ru-1")
        assertEquals("ru-1", settings.settings.value.voiceRu)
        assertEquals("ru-1", vm.state.value.voiceRu.selectedId)
        // белорусский не затронут
        assertNull(settings.settings.value.voiceBe)

        vm.onVoice(Language.RU, null)
        assertNull(settings.settings.value.voiceRu)
        assertNull(vm.state.value.voiceRu.selectedId)
    }

    // выбор белорусского голоса хранится отдельно от русского
    @Test
    fun vybor_belorusskogo_golosa_otdelno_ot_russkogo() {
        val vm = vm()
        vm.onVoice(Language.BE, "be-1")
        assertEquals("be-1", settings.settings.value.voiceBe)
        assertNull(settings.settings.value.voiceRu)
    }

    // после перезапуска (новая ViewModel) выбор на месте
    @Test
    fun vybor_golosa_perezhivaet_perezapusk() {
        output.voicesByLanguage[Language.RU] = ruVoices
        vm().onVoice(Language.RU, "ru-1")
        assertEquals("ru-1", vm().state.value.voiceRu.selectedId)
    }

    // выбранный голос пропал: причину называет синтез речи
    @Test
    fun propavshiy_golos_prichina_ot_sinteza() {
        output.voicesByLanguage[Language.RU] = ruVoices
        output.problems[Language.RU] = "Голос не скачан, звучит голос по умолчанию"
        settings.update { it.copy(voiceRu = "ru-9") }
        val s = vm().state.value
        assertEquals(UiText.Raw("Голос не скачан, звучит голос по умолчанию"), s.voiceRu.problem)
    }

    // синтез причину не назвал, но выбранного голоса в списке нет - всё равно видно, почему звучит голос по умолчанию
    @Test
    fun propavshiy_golos_svoya_prichina_esli_sintez_molchit() {
        output.voicesByLanguage[Language.RU] = ruVoices
        settings.update { it.copy(voiceRu = "ru-9") }
        assertEquals(UiText.Res(R.string.voice_missing), vm().state.value.voiceRu.problem)
    }

    // выбор живого голоса снимает сообщение о проблеме
    @Test
    fun vybor_zhivogo_golosa_snimaet_problemu() {
        output.voicesByLanguage[Language.RU] = ruVoices
        settings.update { it.copy(voiceRu = "ru-9") }
        val vm = vm()
        assertNotNull(vm.state.value.voiceRu.problem)
        vm.onVoice(Language.RU, "ru-1")
        assertNull(vm.state.value.voiceRu.problem)
    }

    // движение ползунка меняет только экран и не пишет в настройки; запись - когда ползунок отпущен
    @Test
    fun temp_i_vysota_pishutsya_tolko_posle_otpuskaniya() {
        val vm = vm()
        val before = settings.settings.value
        vm.onSpeechRate(0.7f)
        vm.onSpeechRate(0.75f)
        vm.onSpeechPitch(9f)
        assertEquals(0.75f, vm.state.value.speechRate, 0.0001f)
        assertEquals(1.5f, vm.state.value.speechPitch, 0.0001f)
        assertEquals(before, settings.settings.value)

        vm.commitSpeech()
        assertEquals(0.75f, settings.settings.value.speechRate, 0.0001f)
        assertEquals(1.5f, settings.settings.value.speechPitch, 0.0001f)
    }

    // темп не выходит за 0,5-1,5
    @Test
    fun temp_ne_vyhodit_za_predely() {
        val vm = vm()
        vm.onSpeechRate(0.1f)
        assertEquals(0.5f, vm.state.value.speechRate, 0.0001f)
        vm.onSpeechRate(7f)
        assertEquals(1.5f, vm.state.value.speechRate, 0.0001f)
    }

    // «Проверить голос»: русская и белорусская фразы на своём языке, с именем ребёнка
    @Test
    fun proverit_golos_govorit_frazu_na_yazyke() {
        val vm = vm()
        vm.testVoice(Language.RU)
        vm.testVoice(Language.BE)
        assertEquals(
            listOf("Привет, Иван! Давай почитаем." to Language.RU, "Прывітанне, Иван! Давай пачытаем." to Language.BE),
            output.spoken,
        )
        assertNull(vm.state.value.testingVoice)
    }

    // нет голоса для языка - проверочная фраза не звучит, на экране сказано почему
    @Test
    fun proverit_golos_bez_golosa_pokazyvaet_soobshchenie() {
        output.support = LanguageSupport.NOT_SUPPORTED
        val vm = vm()
        vm.testVoice(Language.BE)
        assertTrue(output.spoken.isEmpty())
        assertEquals(UiText.Res(R.string.voice_not_supported_be), vm.state.value.voiceMessage)
    }

    // после проверки голоса причина, названная синтезом, появляется в настройках
    @Test
    fun posle_proverki_golosa_obnovlyaetsya_prichina() {
        output.voicesByLanguage[Language.RU] = ruVoices
        settings.update { it.copy(voiceRu = "ru-1") }
        val vm = vm()
        assertNull(vm.state.value.voiceRu.problem)
        output.problems[Language.RU] = "Голос требует интернет, а сети нет"
        vm.testVoice(Language.RU)
        assertEquals(UiText.Raw("Голос требует интернет, а сети нет"), vm.state.value.voiceRu.problem)
    }

    // ---- проверка модели --------------------------------------------------------

    // проверка идёт с текущими значениями полей, даже несохранёнными: модель и введённый ключ
    @Test
    fun proverka_modeli_beret_nesohranennye_znacheniya_poley() {
        val vm = vm()
        vm.onChatModel("novaya/model")
        vm.onApiKey(" sk-vvedennyy ")
        vm.checkModel(AiTask.CHAT)

        val config = probe.configs.single()
        assertEquals("novaya/model", config.model)
        assertEquals("sk-vvedennyy", config.apiKey)
        assertEquals(probe.result, vm.state.value.probeChat.result)
        assertFalse(vm.state.value.probeChat.running)
        assertNull(vm.state.value.probeChat.error)
        // сама проверка ничего не сохраняет
        assertEquals(AiPresets.DEFAULT.chatModel, settings.settings.value.chatModel)
        assertNull(secrets.apiKey)
    }

    // поле ключа пустое - берётся сохранённый ключ
    @Test
    fun proverka_modeli_beret_sohranennyy_klyuch() {
        secrets.apiKey = "sk-sohranennyy"
        vm().checkModel(AiTask.VISION)
        assertEquals("sk-sohranennyy", probe.configs.single().apiKey)
    }

    // модель для фото и модель беседы проверяются каждая по своему полю
    @Test
    fun proverka_modeli_foto_i_besedy_po_svoim_polyam() {
        secrets.apiKey = "sk"
        val vm = vm()
        vm.onVisionModel("foto/model")
        vm.onChatModel("beseda/model")
        vm.checkModel(AiTask.VISION)
        vm.checkModel(AiTask.CHAT)
        assertEquals(listOf("foto/model", "beseda/model"), probe.configs.map { it.model })
        assertNotNull(vm.state.value.probeVision.result)
        assertNotNull(vm.state.value.probeChat.result)
    }

    // выбранная, но не сохранённая служба: адрес и протокол берутся у её набора
    @Test
    fun proverka_modeli_nesohranennaya_sluzhba_beret_adres_nabora() {
        secrets.apiKey = "sk"
        val vm = vm()
        vm.onService(AiPresets.ANTHROPIC.title)
        vm.checkModel(AiTask.CHAT)
        val config = probe.configs.single()
        assertEquals(AiPresets.ANTHROPIC.baseUrl, config.baseUrl)
        assertEquals(AiPresets.ANTHROPIC.protocol, config.protocol)
        assertEquals(AiPresets.ANTHROPIC.chatModel, config.model)
    }

    // сохранённая служба: адрес и протокол из настроек
    @Test
    fun proverka_modeli_sohranennaya_sluzhba_beret_adres_iz_nastroek() {
        secrets.apiKey = "sk"
        settings.update { it.copy(baseUrl = "https://moy.adres/v1") }
        vm().checkModel(AiTask.CHAT)
        assertEquals("https://moy.adres/v1", probe.configs.single().baseUrl)
    }

    // ключа нет ни в поле, ни в хранилище - модель не вызывается, на экране просьба ввести ключ
    @Test
    fun proverka_modeli_bez_klyucha_ne_zovet_model() {
        val vm = vm()
        vm.checkModel(AiTask.CHAT)
        assertTrue(probe.configs.isEmpty())
        assertEquals(UiText.Res(R.string.probe_no_key), vm.state.value.probeChat.error)
        assertFalse(vm.state.value.probeChat.running)
    }

    // пустое поле модели - просьба указать модель
    @Test
    fun proverka_modeli_bez_modeli_prosit_ukazat() {
        secrets.apiKey = "sk"
        val vm = vm()
        vm.onChatModel("  ")
        vm.checkModel(AiTask.CHAT)
        assertTrue(probe.configs.isEmpty())
        assertEquals(UiText.Res(R.string.probe_no_model), vm.state.value.probeChat.error)
    }

    // неудачный итог (ключ не принят) показывается как результат, а не как падение
    @Test
    fun proverka_modeli_pokazyvaet_otkaz_kak_rezultat() {
        secrets.apiKey = "sk"
        probe.result = probe.result.copy(
            keyAccepted = ProbeCheck.FAIL,
            modelKnown = ProbeCheck.NOT_CHECKED,
            textWorks = ProbeCheck.NOT_CHECKED,
            imageWorks = ProbeCheck.NOT_CHECKED,
            summary = "Служба не приняла ключ.",
        )
        val vm = vm()
        vm.checkModel(AiTask.CHAT)
        val result = vm.state.value.probeChat.result
        assertEquals(ProbeCheck.FAIL, result?.keyAccepted)
        assertEquals("Служба не приняла ключ.", result?.summary)
    }

    // проверка бросила неожиданное - на экране ошибка, кнопка снова доступна
    @Test
    fun proverka_modeli_oshibka_ne_valit_ekran() {
        secrets.apiKey = "sk"
        probe.failWith = IllegalStateException("сбой")
        val vm = vm()
        vm.checkModel(AiTask.CHAT)
        val p = vm.state.value.probeChat
        assertEquals(UiText.Res(R.string.error_unknown), p.error)
        assertFalse(p.running)
        assertNull(p.result)
    }

    // правка модели, ключа или службы делает прежний итог устаревшим
    @Test
    fun pravka_polya_sbrasyvaet_staryy_itog() {
        secrets.apiKey = "sk"
        val vm = vm()
        vm.checkModel(AiTask.CHAT)
        vm.checkModel(AiTask.VISION)
        vm.onChatModel("drugaya")
        assertNull(vm.state.value.probeChat.result)
        assertNotNull(vm.state.value.probeVision.result)
        vm.onApiKey("новый")
        assertNull(vm.state.value.probeVision.result)
    }
}
