package ua.ami.shiftplan.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Easter egg overlay triggered by 7 consecutive taps (<=600ms apart) on the authors caption.
 * Uses pure Compose Canvas + Animatable (zero extra libraries):
 * - 3 "A cycle" arcs draw sequentially
 * - Center dot bounces (spring allowed specifically here)
 * - Outer ring rotates once
 * - "Ami × Ryoni" fades in (~2.5s total) then fades out
 * Respects system animation scale by displaying the static icon + caption.
 * Tapping anywhere or pressing Back dismisses immediately.
 */
@Composable
fun ACycleEasterEggOverlay(
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)

    val animationsEnabled = rememberAnimationsEnabled()
    val overlayAlpha = remember { Animatable(if (animationsEnabled) 0f else 1f) }
    val arc1 = remember { Animatable(if (animationsEnabled) 0f else 1f) }
    val arc2 = remember { Animatable(if (animationsEnabled) 0f else 1f) }
    val arc3 = remember { Animatable(if (animationsEnabled) 0f else 1f) }
    val dotScale = remember { Animatable(if (animationsEnabled) 0f else 1f) }
    val ringRotation = remember { Animatable(0f) }
    val textAlpha = remember { Animatable(if (animationsEnabled) 0f else 1f) }

    LaunchedEffect(animationsEnabled) {
        if (!animationsEnabled) return@LaunchedEffect
        launch {
            overlayAlpha.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
        }
        arc1.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
        arc2.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
        arc3.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
        launch {
            dotScale.animateTo(
                1f,
                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
            )
        }
        launch {
            ringRotation.animateTo(360f, tween(700, easing = FastOutSlowInEasing))
        }
        textAlpha.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
        // Hold briefly so user sees "Ami × Ryoni", then fade out (~2.5s total)
        overlayAlpha.animateTo(0f, tween(durationMillis = 360, delayMillis = 520, easing = FastOutSlowInEasing))
        onDismiss()
    }

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha.value }
            .background(Color(0xD80A1916))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onDismiss,
            )
            .testTag("easter_egg_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Canvas(modifier = Modifier.size(168.dp)) {
                val strokeWidth = size.minDimension * 0.105f
                val inset = strokeWidth * 1.15f
                val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                val topLeft = Offset(inset, inset)
                val center = Offset(size.width / 2f, size.height / 2f)

                rotate(degrees = ringRotation.value, pivot = center) {
                    val arcColors = listOf(
                        Color(0xFF2DD4BF),
                        Color(0xFFFFFFFF),
                        Color(0xFFFBBF24),
                    )
                    val progresses = listOf(arc1.value, arc2.value, arc3.value)
                    val startAngles = listOf(-90f, 30f, 150f)
                    val maxSweep = 92f

                    for (i in 0..2) {
                        val sweep = maxSweep * progresses[i]
                        if (sweep > 0.5f) {
                            drawArc(
                                color = arcColors[i],
                                startAngle = startAngles[i],
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                            )
                        }
                    }
                }

                // Bouncing center dot
                val dotRadius = size.minDimension * 0.11f * dotScale.value.coerceAtLeast(0f)
                if (dotRadius > 0.5f) {
                    drawCircle(
                        color = Color.White,
                        radius = dotRadius,
                        center = center,
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            Text(
                text = "Ami × Ryoni",
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
                modifier = Modifier.graphicsLayer { alpha = textAlpha.value },
            )
        }
    }
}
