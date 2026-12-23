package ua.ami.shiftplan

import android.app.NotificationManager
import android.content.Context
import android.provider.AlarmClock
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ua.ami.shiftplan.platform.ReminderScheduler

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderSchedulerTest {

    @Test
    fun `buildSystemAlarmIntent includes time and exact reminder text without repeating days`() {
        val text = "Выход на смену, взять пропуск"
        val intent = ReminderScheduler.buildSystemAlarmIntent(
            timeMinutes = 6 * 60 + 45,
            message = text,
            skipUi = false,
        )

        assertEquals(AlarmClock.ACTION_SET_ALARM, intent.action)
        assertEquals(6, intent.getIntExtra(AlarmClock.EXTRA_HOUR, -1))
        assertEquals(45, intent.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))
        assertEquals(text, intent.getStringExtra(AlarmClock.EXTRA_MESSAGE))
        assertFalse(intent.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, true))
        assertFalse(intent.hasExtra(AlarmClock.EXTRA_DAYS))
    }

    @Test
    fun `ensureChannel creates both reminder and alarm channels`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ReminderScheduler.ensureChannel(context)

        val nm = context.getSystemService(NotificationManager::class.java)
        assertNotNull(nm.getNotificationChannel(ReminderScheduler.CHANNEL_ID))
        assertNotNull(nm.getNotificationChannel(ReminderScheduler.ALARM_CHANNEL_ID))
        assertTrue(ReminderScheduler.notificationIdFor(20260L) >= 0)
    }
}
