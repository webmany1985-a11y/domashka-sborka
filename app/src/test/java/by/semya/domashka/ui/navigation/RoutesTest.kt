package by.semya.domashka.ui.navigation

import android.content.Context
import android.os.Bundle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import by.semya.domashka.ui.viewmodel.ActiveTask
import androidx.compose.material3.Text
import androidx.navigation.NavType
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.navigation.NavHostController
import androidx.navigation.navArgument
import androidx.test.core.app.ApplicationProvider
import by.semya.domashka.core.diary.DiaryRequest
import by.semya.domashka.ui.viewmodel.diaryEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Маршруты дневника и режима «Домашнее задание»: аргументы доходят, обычный вход без аргумента работает. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RoutesTest {
    /** [withHost] — с владельцем жизненного цикла и хранилищем ViewModel, как в приложении; [restore] — состояние после выгрузки процесса. */
    private fun controller(withHost: Boolean = false, restore: Bundle? = null): NavHostController {
        val nav = NavHostController(ApplicationProvider.getApplicationContext<Context>())
        nav.navigatorProvider.addNavigator(ComposeNavigator())
        if (withHost) {
            val owner = object : LifecycleOwner {
                val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
                override val lifecycle: Lifecycle get() = registry
            }
            nav.setLifecycleOwner(owner)
            nav.setViewModelStore(ViewModelStore())
        }
        if (restore != null) nav.restoreState(restore)
        nav.graph = nav.createGraph(startDestination = Routes.HOME) {
            composable(Routes.HOME) { Text("home") }
            composable(
                Routes.DIARY_PATTERN,
                arguments = listOf(navArgument("noChecks") { type = NavType.BoolType; defaultValue = false }),
            ) { Text("diary") }
            composable(
                Routes.PAGES,
                arguments = listOf(
                    navArgument("id") { type = NavType.StringType },
                    navArgument("page") { type = NavType.IntType; defaultValue = -1 },
                ),
            ) { Text("pages") }
            composable(
                Routes.HOMEWORK_PATTERN,
                arguments = listOf(navArgument("diaryId") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { Text("homework") }
            composable(Routes.DIARY_CHECK, arguments = listOf(navArgument("diaryId") { type = NavType.StringType })) { Text("check") }
        }
        return nav
    }

    private fun launchWith(nav: NavHostController, request: DiaryRequest, inTask: Boolean, busy: IntArray = IntArray(1)) =
        runBlocking {
            handleDiaryLaunch(
                nav, request, load = { listOf(diaryEntry("d1", "2026-10-12")) }, today = "2026-10-12",
                taskInProgress = { inTask }, onBusy = { busy[0]++ },
            )
        }

    @Test
    fun ssylka_posredi_zadaniya_ne_peresobiraet_stek() {
        val nav = controller()
        nav.navigate(Routes.homework())
        val before = nav.currentBackStack.value.map { it.id }
        val busy = IntArray(1)
        assertFalse(launchWith(nav, DiaryRequest(null, check = true), inTask = true, busy))
        assertEquals(1, busy[0])
        assertEquals(Routes.HOMEWORK_PATTERN, nav.currentBackStackEntry?.destination?.route)
        assertEquals(before, nav.currentBackStack.value.map { it.id })
    }

    @Test
    fun zadanie_potom_stranitsa_uchebnika_potom_ssylka_stek_ne_trogaet() {
        val nav = controller()
        val active = by.semya.domashka.ui.viewmodel.ActiveTask().also { it.inProgress = true }
        nav.navigate(Routes.homework())
        nav.navigate(Routes.pages("book1", 3)) // экран задания ушёл из композиции, признак держит ViewModel
        val before = nav.currentBackStack.value.map { it.id }
        val busy = IntArray(1)
        assertFalse(launchWith(nav, DiaryRequest(null, check = true), inTask = active.inProgress, busy))
        assertEquals(1, busy[0])
        assertEquals(before, nav.currentBackStack.value.map { it.id })
    }

    // Ж3: процесс выгружен, пока поверх задания открыта страница учебника; ViewModel задания ещё нет,
    // признак в памяти false — отметка в записи стека не даёт ссылке снять задание
    @Test
    fun zadanie_stranitsa_vygruzka_processa_ssylka_stek_ne_trogaet() {
        val before = controller(withHost = true)
        before.navigate(Routes.homework())
        before.currentBackStackEntry!!.savedStateHandle[ActiveTask.KEY_IN_PROGRESS] = true // ставит экран задания
        before.navigate(Routes.pages("book1", 3))
        val saved = before.saveState()!!

        val nav = controller(withHost = true, restore = saved)
        val routes = nav.currentBackStack.value.mapNotNull { it.destination.route }
        assertEquals(listOf(Routes.HOME, Routes.HOMEWORK_PATTERN, Routes.PAGES), routes)
        assertTrue(nav.homeworkTaskMarked())
        val busy = IntArray(1)
        assertFalse(launchWith(nav, DiaryRequest(null, check = true), inTask = false, busy))
        assertEquals(1, busy[0])
        assertEquals(routes, nav.currentBackStack.value.mapNotNull { it.destination.route })
    }

    @Test
    fun zakonchennoe_zadanie_v_steke_ssylku_ne_blokiruet() {
        val nav = controller(withHost = true)
        nav.navigate(Routes.homework())
        nav.currentBackStackEntry!!.savedStateHandle[ActiveTask.KEY_IN_PROGRESS] = false // задание закончено
        nav.navigate(Routes.pages("book1", 3))
        assertFalse(nav.homeworkTaskMarked())
        assertTrue(launchWith(nav, DiaryRequest(null, check = false), inTask = false))
        assertEquals(listOf(Routes.HOME, Routes.DIARY_PATTERN), nav.currentBackStack.value.mapNotNull { it.destination.route })
    }

    @Test
    fun ssylka_bez_zadaniya_stroit_glavnaya_dnevnik_proverka() {
        val nav = controller()
        nav.navigate(Routes.homework()) // экран режима открыт, но задания нет (выбор предмета)
        assertTrue(launchWith(nav, DiaryRequest(null, check = true), inTask = false))
        // Сборка 74: «проверь» ведёт на проверку из дневника (режим по предмету), а не в многошаговый режим
        assertEquals(Routes.DIARY_CHECK, nav.currentBackStackEntry?.destination?.route)
        assertEquals("d1", nav.currentBackStackEntry?.arguments?.getString("diaryId"))
        assertEquals(
            listOf(Routes.HOME, Routes.DIARY_PATTERN, Routes.DIARY_CHECK),
            nav.currentBackStack.value.mapNotNull { it.destination.route },
        )
    }

    @Test
    fun obychnyy_vhod_v_rezhim_bez_argumenta() {
        val nav = controller()
        nav.navigate(Routes.homework())
        assertEquals(Routes.HOMEWORK_PATTERN, nav.currentBackStackEntry?.destination?.route)
        assertNull(nav.currentBackStackEntry?.arguments?.getString("diaryId"))
    }

    @Test
    fun proverit_peredaet_id_zapisi() {
        val nav = controller()
        nav.navigate(Routes.homework("a b/1"))
        assertEquals("a b/1", nav.currentBackStackEntry?.arguments?.getString("diaryId"))
    }

    @Test
    fun dnevnik_s_soobscheniem_i_bez() {
        val nav = controller()
        nav.navigate(Routes.diary())
        assertFalse(nav.currentBackStackEntry!!.arguments!!.getBoolean("noChecks"))
        nav.navigate(Routes.diary(noChecks = true)) { popUpTo(Routes.HOME) }
        assertTrue(nav.currentBackStackEntry!!.arguments!!.getBoolean("noChecks"))
        // Главная осталась под дневником
        assertEquals(2, nav.currentBackStack.value.count { it.destination.route != null })
    }
}
