package ua.ami.shiftplan

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import ua.ami.shiftplan.platform.UpdateNotifier
import ua.ami.shiftplan.ui.main.MainScreen
import ua.ami.shiftplan.ui.settings.resolveEffectiveLocaleTag
import ua.ami.shiftplan.ui.theme.ShiftPlanTheme

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as ShiftPlanApp).container

        // Apply saved language (or system auto-selection) once on cold start if none set
        lifecycleScope.launch {
            val currentLocales = AppCompatDelegate.getApplicationLocales()
            if (currentLocales.isEmpty) {
                val savedTag = container.settingsStore.getSettings().languageTag
                val effective = resolveEffectiveLocaleTag(savedTag)
                AppCompatDelegate.setApplicationLocales(
                    LocaleListCompat.forLanguageTags(effective)
                )
            }
        }

        handleIncomingIntent(intent, container)

        setContent {
            ShiftPlanTheme {
                MainScreen(container = container)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val container = (application as ShiftPlanApp).container
        handleIncomingIntent(intent, container)
    }

    private fun handleIncomingIntent(intent: Intent?, container: AppContainer) {
        if (intent == null) return
        when (intent.action) {
            ACTION_SHORTCUT_TODAY, ACTION_SHORTCUT_ADD_SHIFT, ACTION_SHORTCUT_STATS -> {
                container.pendingShortcutAction.value = intent.action
                intent.action = Intent.ACTION_MAIN
                return
            }
        }
        if (!intent.getBooleanExtra(UpdateNotifier.EXTRA_OPEN_UPDATE_DIALOG, false)) return
        // Consume extra so rotating the screen does not re-trigger the popup
        intent.removeExtra(UpdateNotifier.EXTRA_OPEN_UPDATE_DIALOG)

        if (intent.getBooleanExtra(UpdateNotifier.EXTRA_PREVIEW_UPDATE, false)) {
            val versionCode = intent.getIntExtra(
                UpdateNotifier.EXTRA_PREVIEW_VERSION_CODE,
                BuildConfig.VERSION_CODE + 1,
            )
            val versionName = intent.getStringExtra(UpdateNotifier.EXTRA_PREVIEW_VERSION_NAME)
                ?.takeIf { it.isNotBlank() }
                ?: UpdateNotifier.defaultPreviewVersionName()
            val patchBytes = intent.getLongExtra(
                UpdateNotifier.EXTRA_PREVIEW_PATCH_BYTES,
                UpdateNotifier.DEFAULT_PREVIEW_PATCH_BYTES,
            )
            val fullBytes = intent.getLongExtra(
                UpdateNotifier.EXTRA_PREVIEW_FULL_BYTES,
                UpdateNotifier.DEFAULT_PREVIEW_FULL_BYTES,
            )
            val notes = intent.getStringExtra(UpdateNotifier.EXTRA_PREVIEW_NOTES).orEmpty()
            container.updateManager.showPreviewUpdate(
                versionCode = versionCode,
                versionName = versionName,
                patchSizeBytes = patchBytes,
                fullSizeBytes = fullBytes,
                customNotes = notes,
            )
        } else {
            container.updateManager.checkForUpdates(isManual = true)
        }
    }

    companion object {
        const val ACTION_SHORTCUT_TODAY = "ua.ami.shiftplan.SHORTCUT_TODAY"
        const val ACTION_SHORTCUT_ADD_SHIFT = "ua.ami.shiftplan.SHORTCUT_ADD_SHIFT"
        const val ACTION_SHORTCUT_STATS = "ua.ami.shiftplan.SHORTCUT_STATS"
    }
}
