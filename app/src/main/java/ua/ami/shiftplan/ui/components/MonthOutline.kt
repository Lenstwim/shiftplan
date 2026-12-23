package ua.ami.shiftplan.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import java.time.YearMonth

/**
 * Draws a crisp continuous stepped polygon silhouette strictly around the cells
 * belonging to [yearMonth] inside a [rows] x 7 calendar grid.
 */
fun DrawScope.drawMonthSilhouetteOutline(
    yearMonth: YearMonth,
    rows: Int,
    strokeColor: Color,
    strokeWidthPx: Float,
    drawShadow: Boolean = true,
) {
    val firstDay = yearMonth.atDay(1)
    val leadingEmpty = firstDay.dayOfWeek.value - 1
    val daysInMonth = yearMonth.lengthOfMonth()

    val cellW = size.width / 7f
    val cellH = size.height / rows.toFloat()

    fun inMonth(r: Int, c: Int): Boolean {
        if (r < 0 || r >= rows || c < 0 || c >= 7) return false
        val dayNum = r * 7 + c - leadingEmpty + 1
        return dayNum in 1..daysInMonth
    }

    val segments = mutableListOf<Pair<Offset, Offset>>()
    val inset = strokeWidthPx / 2f

    for (r in 0 until rows) {
        for (c in 0 until 7) {
            if (!inMonth(r, c)) continue
            val left = (c * cellW).coerceAtLeast(inset)
            val right = ((c + 1) * cellW).coerceAtMost(size.width - inset)
            val top = (r * cellH).coerceAtLeast(inset)
            val bottom = ((r + 1) * cellH).coerceAtMost(size.height - inset)

            if (!inMonth(r - 1, c)) segments += Offset(left, top) to Offset(right, top)
            if (!inMonth(r + 1, c)) segments += Offset(left, bottom) to Offset(right, bottom)
            if (!inMonth(r, c - 1)) segments += Offset(left, top) to Offset(left, bottom)
            if (!inMonth(r, c + 1)) segments += Offset(right, top) to Offset(right, bottom)
        }
    }

    if (drawShadow) {
        val shadowOffset = Offset(0f, strokeWidthPx * 0.65f)
        val shadowColor = Color.Black.copy(alpha = 0.16f)
        segments.forEach { (start, end) ->
            drawLine(
                color = shadowColor,
                start = start + shadowOffset,
                end = end + shadowOffset,
                strokeWidth = strokeWidthPx * 1.9f,
                cap = StrokeCap.Round,
            )
        }
    }

    segments.forEach { (start, end) ->
        drawLine(
            color = strokeColor,
            start = start,
            end = end,
            strokeWidth = strokeWidthPx,
            cap = StrokeCap.Round,
        )
    }
}
