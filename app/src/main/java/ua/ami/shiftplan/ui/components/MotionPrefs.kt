package ua.ami.shiftplan.ui.components

import android.animation.ValueAnimator
import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Respects system animation scale ("Remove animations" / Animator duration scale = 0).
 * Keeps all UI transitions between 150-300ms using clean tweens (no springs or delays).
 */
object MotionTokens {
    const val FAST_MS = 150
    const val STANDARD_MS = 220
    const val EMPHASIZED_MS = 280
}

fun areSystemAnimationsEnabled(context: Context): Boolean {
    return runCatching {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
        scale > 0f && ValueAnimator.areAnimatorsEnabled()
    }.getOrDefault(true)
}

@Composable
fun rememberAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) { areSystemAnimationsEnabled(context) }
}

fun <T> motionTween(enabled: Boolean, durationMillis: Int = MotionTokens.STANDARD_MS): TweenSpec<T> {
    return tween(
        durationMillis = if (enabled) durationMillis.coerceIn(150, 300) else 0,
        delayMillis = 0,
        easing = FastOutSlowInEasing,
    )
}
