package ua.ami.shiftplan

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import ua.ami.shiftplan.data.prefs.SettingsStore
import ua.ami.shiftplan.data.update.UpdateManager
import ua.ami.shiftplan.data.update.UpdateManifest
import ua.ami.shiftplan.data.update.UpdatePlanner
import ua.ami.shiftplan.data.update.UpdateSelection
import ua.ami.shiftplan.data.update.UpdateSnoozeOptions
import ua.ami.shiftplan.data.update.UpdateStore
import ua.ami.shiftplan.data.update.UpdateUiState
import ua.ami.shiftplan.platform.UpdateNotifier

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdateNotificationTest {
    @Test
    fun showUpdateAvailableNotification_postsNotificationWithOpenPopupIntent() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = context.getSystemService(NotificationManager::class.java)

        val posted = UpdateNotifier.showUpdateAvailableNotification(
            context = context,
            versionCode = 99,
            versionName = "1.0.99",
            patchSizeBytes = 420L * 1024L,
            fullSizeBytes = 9_800L * 1024L,
            isPreview = true,
            previewNotes = "Test line",
        )
        assertTrue(posted)

        val shadowNm = shadowOf(nm)
        val notification = shadowNm.getNotification(UpdateNotifier.NOTIFICATION_ID)
        assertNotNull(notification)

        val contentIntent = shadowOf(notification.contentIntent).savedIntent
        assertEquals(MainActivity::class.java.name, contentIntent.component?.className)
        assertTrue(contentIntent.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_UPDATE_DIALOG, false))
        assertTrue(contentIntent.getBooleanExtra(UpdateNotifier.EXTRA_PREVIEW_UPDATE, false))
        assertEquals("1.0.99", contentIntent.getStringExtra(UpdateNotifier.EXTRA_PREVIEW_VERSION_NAME))
        assertEquals(99, contentIntent.getIntExtra(UpdateNotifier.EXTRA_PREVIEW_VERSION_CODE, 0))
    }

    @Test
    fun showPreviewUpdate_emitsAvailablePreviewPatchState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = UpdateManager(context, UpdateStore(context), SettingsStore(context))

        manager.showPreviewUpdate(
            versionCode = 42,
            versionName = "2.0.0",
            patchSizeBytes = 300_000L,
            fullSizeBytes = 8_000_000L,
            customNotes = "Line 1\nLine 2",
        )

        val state = manager.uiState.value as UpdateUiState.Available
        assertTrue(state.isPreview)
        assertTrue(state.selection is UpdateSelection.Patch)
        assertEquals("2.0.0", state.manifest.latestVersionName)
        assertEquals(listOf("Line 1", "Line 2"), state.manifest.localizedChangelog("ru"))
    }

    @Test
    fun snoozeOptions_clampsBetweenTenMinutesAndTenDays() {
        assertEquals(
            UpdateSnoozeOptions.MIN_DURATION_MILLIS,
            UpdateSnoozeOptions.clamp(1_000L),
        )
        assertEquals(
            UpdateSnoozeOptions.MAX_DURATION_MILLIS,
            UpdateSnoozeOptions.clamp(30L * 24L * 60L * 60L * 1000L),
        )
        val threeHours = 3L * 60L * 60L * 1000L
        assertEquals(threeHours, UpdateSnoozeOptions.clamp(threeHours))
        assertEquals(UpdateSnoozeOptions.MIN_DURATION_MILLIS, UpdateSnoozeOptions.steps.first().durationMillis)
        assertEquals(UpdateSnoozeOptions.MAX_DURATION_MILLIS, UpdateSnoozeOptions.steps.last().durationMillis)
    }

    @Test
    fun snooze_persistsClampedDeadlineSchedulesAlarmAndClearResets() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val store = UpdateStore(context)
        val manager = UpdateManager(context, store, SettingsStore(context))
        val alarmManager = context.getSystemService(AlarmManager::class.java)

        manager.showPreviewUpdate()
        val before = System.currentTimeMillis()
        val applied = manager.snooze(versionCode = 42, durationMillis = 1_000L) // clamped to 10 min
        assertEquals(UpdateSnoozeOptions.MIN_DURATION_MILLIS, applied)
        assertEquals(UpdateUiState.Idle, manager.uiState.value)

        val savedState = withTimeout(5_000L) {
            store.stateFlow.first { it.snoozedUntilMillis > 0L }
        }
        assertTrue(savedState.snoozedUntilMillis >= before + UpdateSnoozeOptions.MIN_DURATION_MILLIS)
        assertTrue(shadowOf(alarmManager).scheduledAlarms.isNotEmpty())

        manager.clearSnooze()
        val clearedState = withTimeout(5_000L) {
            store.stateFlow.first { it.snoozedUntilMillis == 0L }
        }
        assertEquals(0L, clearedState.snoozedUntilMillis)
    }

    @Test
    fun targetedManifest_allowsPublicOrMatchingUuidAndBlocksOthersOrMalformed() {
        val myUuid = "11111111-2222-4333-8444-555555555555"
        val momUuid = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
        val base = UpdateManifest(
            latestVersionCode = 10,
            latestVersionName = "1.0.9",
            fullApkUrl = "https://github.com/Lenstwim/shiftplan/releases/download/v1.0.9/ShiftPlan-1.0.9.apk",
            fullApkSizeBytes = 1024L,
            fullApkSha256 = "0".repeat(64),
        )

        // Empty list = public release for everyone
        assertTrue(UpdatePlanner.isManifestTargetedToDevice(base, emptyList()))
        assertTrue(UpdatePlanner.isManifestTargetedToDevice(base, listOf(momUuid)))

        // Targeted release matches case-insensitively ONLY listed device
        val targeted = base.copy(targetDeviceUuids = listOf(myUuid.uppercase()))
        assertTrue(UpdatePlanner.isManifestTargetedToDevice(targeted, listOf(myUuid)))
        assertTrue(UpdatePlanner.isManifestTargetedToDevice(targeted, listOf(momUuid, myUuid)))
        assertFalse(UpdatePlanner.isManifestTargetedToDevice(targeted, listOf(momUuid)))
        assertFalse(UpdatePlanner.isManifestTargetedToDevice(targeted, emptyList()))

        // Malformed non-empty target list fails closed
        val malformed = base.copy(targetDeviceUuids = listOf("   "))
        assertFalse(UpdatePlanner.isManifestTargetedToDevice(malformed, listOf(myUuid)))
    }

    @Test
    fun localDeviceId_isGeneratedOnceAndPersisted() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val store = UpdateStore(context)
        val first = store.getOrCreateLocalDeviceId()
        val second = store.getOrCreateLocalDeviceId()
        assertTrue(first.matches(Regex("^[0-9a-f-]{36}$")))
        assertEquals(first, second)
    }
}
