package ua.ami.shiftplan

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import ua.ami.shiftplan.ui.main.MainScreen
import ua.ami.shiftplan.ui.settings.resolveEffectiveLocaleTag
import ua.ami.shiftplan.ui.theme.ShiftPlanTheme
import kotlinx.coroutines.launch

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

        setContent {
            ShiftPlanTheme {
                MainScreen(container = container)
            }
        }
    }
}
