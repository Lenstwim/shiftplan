package ua.ami.shiftplan

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import ua.ami.shiftplan.data.prefs.SettingsStore
import ua.ami.shiftplan.data.update.UpdateManager
import ua.ami.shiftplan.data.update.UpdateSelection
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
}
