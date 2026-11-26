package by.semya.domashka.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import by.semya.domashka.core.diary.DiaryLink
import by.semya.domashka.DomashkaApp
import by.semya.domashka.ui.navigation.DomashkaNavHost
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.DiaryLaunch
import by.semya.domashka.update.UpdateRunner

class MainActivity : ComponentActivity() {
    /** Ссылка `domashka://dnevnik…` от JARVIS, ещё не обработанная навигацией. */
    private var diaryLaunch by mutableStateOf<DiaryLaunch?>(null)
    private var launchCounter = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Одинаково на Android 13 и 15 (targetSdk 35): экраны сами учитывают
        // системные панели через Scaffold
        // «Орбита» всегда тёмная: светлые значки строки состояния на тёмном небе
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val container = (application as DomashkaApp).container
        // Ссылку разбираем только при первом запуске: после поворота или перезапуска процесса
        // intent тот же, и дневник открывался бы заново поверх того, где человек уже был
        if (savedInstanceState == null) acceptLink(intent)
        setContent {
            DomashkaTheme {
                DomashkaNavHost(container, launch = diaryLaunch, onLaunchHandled = { diaryLaunch = null })
            }
        }
    }

    // Каждое открытие приложения — обновление дневника и учебников (не чаще раза в полчаса)
    override fun onStart() {
        super.onStart()
        val container = (application as DomashkaApp).container
        container.autoSync.runIfStale()
        // Общий дневник (сборка 57): забрать задания, вписанные на другом телефоне семьи
        by.semya.domashka.mesto.FamilyDiarySync.run(this, container)
    }

    // Свернули приложение — отдать другому телефону то, что вписали (фото, голос, вручную)
    override fun onStop() {
        super.onStop()
        by.semya.domashka.mesto.FamilyDiarySync.run(this, (application as DomashkaApp).container)
    }

    // launchMode singleTop: ссылка, пришедшая в уже открытое приложение, попадает сюда, а не в onCreate
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptLink(intent)
    }

    private fun acceptLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val request = intent.dataString?.let(DiaryLink::parse) ?: return
        diaryLaunch = DiaryLaunch(request, ++launchCounter)
    }

    override fun onResume() {
        super.onResume()
        // Установщик открывается сразу только при видимом приложении
        UpdateRunner.foreground = true
    }

    override fun onPause() {
        UpdateRunner.foreground = false
        super.onPause()
    }
}
