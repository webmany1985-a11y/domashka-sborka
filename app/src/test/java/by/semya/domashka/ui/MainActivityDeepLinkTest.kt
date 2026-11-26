package by.semya.domashka.ui

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Ссылка `domashka://dnevnik…` (так открывает JARVIS): при запуске и в уже открытое приложение
 * не роняет Activity, в том числе когда непроверенных заданий нет и когда ссылка с чужим предметом.
 * Выбор задания и маршруты проверяются отдельно (DiaryLogicTest, RoutesTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MainActivityDeepLinkTest {
    private fun link(uri: String) = Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
        .setAction(Intent.ACTION_VIEW)
        .setData(Uri.parse(uri))

    @Test
    fun zapusk_po_ssylke_proverki() {
        ActivityScenario.launch<MainActivity>(link("domashka://dnevnik?predmet=math&proverka=1")).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.recreate()
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
        }
    }

    @Test
    fun ssylka_v_otkrytoe_prilozhenie() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller.newIntent(link("domashka://dnevnik"))
        controller.newIntent(link("domashka://dnevnik?predmet=ne-predmet&proverka=1"))
        controller.newIntent(link("https://example.org/"))
        assertEquals(Lifecycle.State.RESUMED, controller.get().lifecycle.currentState)
        controller.pause().stop().destroy()
    }
}
