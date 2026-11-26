package by.semya.domashka.mesto

import android.app.AlarmManager
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Будильник места (сборка 66): будит спящий телефон ребёнка к проверке и поднимает выгруженную службу. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class MestoAlarmTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val am = app.getSystemService(AlarmManager::class.java)

    @Test fun scheduleSetsWakeupAlarmThatSurvivesIdle() {
        val now = SystemClock.elapsedRealtime()
        MestoAlarm.schedule(app, 7 * 60_000L)
        val a = shadowOf(am).nextScheduledAlarm
        assertNotNull(a)
        assertEquals(AlarmManager.ELAPSED_REALTIME_WAKEUP, a!!.type)
        assertEquals(now + 7 * 60_000L, a.triggerAtTime)
        assertTrue("должен будить и в спящем режиме", a.isAllowWhileIdle)
        // Повтор заменяет прежний, а не копит будильники
        MestoAlarm.schedule(app, 60_000L)
        assertEquals(1, shadowOf(am).scheduledAlarms.size)
        assertEquals(now + 60_000L, shadowOf(am).nextScheduledAlarm!!.triggerAtTime)
    }

    @Test fun alarmTargetsReceiverWithTick() {
        MestoAlarm.schedule(app, 60_000L)
        val pi = shadowOf(am).nextScheduledAlarm!!.operation
        val intent = shadowOf(pi).savedIntent
        assertEquals(MestoAlarm.ACTION_TICK, intent.action)
        assertEquals(MestoAlarm.Receiver::class.java.name, intent.component!!.className)
    }

    @Test fun trackingOffCancelsAlarmOnTick() {
        // Отслеживание не включено (роль не выбрана): будильник сработал — служба не запускается, будильник снят
        MestoAlarm.schedule(app, 60_000L)
        MestoAlarm.Receiver().onReceive(app, Intent(MestoAlarm.ACTION_TICK))
        assertNull(shadowOf(am).nextScheduledAlarm)
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun foreignBroadcastIsIgnored() {
        MestoAlarm.schedule(app, 60_000L)
        MestoAlarm.Receiver().onReceive(app, Intent("чужое"))
        assertNotNull(shadowOf(am).nextScheduledAlarm)
    }
}
