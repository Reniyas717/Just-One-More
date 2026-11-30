package com.reniyas.justonemore

import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import java.time.format.DateTimeFormatter
import kotlin.math.ceil

internal fun duration(milliseconds: Long): String {
    val seconds = milliseconds / 1_000
    val minutes = seconds / 60
    return when {
        minutes >= 60 -> "${minutes / 60}h ${minutes % 60}m"
        minutes > 0 && seconds % 60 == 0L -> "${minutes}m"
        minutes > 0 -> "${minutes}m ${seconds % 60}s"
        else -> "${seconds}s"
    }
}

internal class WeekChart(
    private val style: ScreenStyle,
    private val days: List<DayUsage>
) : View(style.activity) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = this@WeekChart.style.numeric
    }
    private val dayName = DateTimeFormatter.ofPattern("EEE")
    private val fullDay = DateTimeFormatter.ofPattern("EEEE, MMM d")
    private val topValue = chartUpperBound(days.maxOfOrNull { it.milliseconds ?: 0L } ?: 0L)

    init {
        minimumHeight = style.dp(192)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = days.joinToString(". ") { entry ->
            "${entry.day.format(fullDay)}, ${entry.milliseconds?.let(::duration) ?: "no recorded time"}"
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(suggestedMinimumHeight, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val dp = style::dp
        val yTop = dp(14).toFloat()
        val base = height - dp(30).toFloat()
        val labelSize = dp(11).toFloat()
        val xEnd = width - dp(2).toFloat()
        paint.textSize = labelSize
        val xStart = paint.measureText(axisDuration(topValue)) + dp(12)
        val slot = (xEnd - xStart) / days.size
        if (slot <= 0 || base <= yTop) return
        val mid = (yTop + base) / 2
        paint.strokeWidth = dp(1).toFloat()

        for ((value, y) in listOf(topValue to yTop, topValue / 2 to mid, 0L to base)) {
            paint.color = style.edge
            canvas.drawLine(xStart, y, xEnd, y, paint)
            paint.color = style.muted
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText(axisDuration(value), 0f, y + labelSize * .34f, paint)
        }
        val half = slot * .27f
        days.forEachIndexed { index, entry ->
            val center = xStart + slot * (index + .5f)
            val measured = entry.milliseconds
            if (measured != null && measured > 0) {
                val barTop = base - (base - yTop) * (measured.toDouble() / topValue).toFloat()
                val radius = minOf(dp(3).toFloat(), (base - barTop) / 2)
                paint.color = if (index == days.lastIndex) style.accent else style.bar
                canvas.drawRoundRect(center - half, barTop, center + half, base, radius, radius, paint)
            } else {
                val markY = if (measured == null) base - dp(4) else base
                paint.color = if (measured == null) style.edge else style.muted
                val markHalf = if (measured == null) half * .45f else half
                canvas.drawLine(center - markHalf, markY, center + markHalf, markY, paint)
            }
            paint.color = if (index == days.lastIndex) style.ink else style.muted
            paint.textAlign = Paint.Align.CENTER
            val day = entry.day.format(dayName)
            val dayWidth = paint.measureText(day)
            if (dayWidth > slot - dp(2)) paint.textSize *= (slot - dp(2)).coerceAtLeast(1f) / dayWidth
            canvas.drawText(day, center, base + dp(20), paint)
            paint.textSize = labelSize
        }
    }
}

internal fun chartUpperBound(milliseconds: Long): Long {
    val minute = 60_000L
    val levels = listOf(2L, 4L, 6L, 10L, 20L, 30L, 60L, 90L, 120L, 180L, 240L, 360L, 480L, 720L, 1440L)
    return levels.firstOrNull { it * minute >= milliseconds }?.times(minute)
        ?: (ceil(milliseconds / (120.0 * minute)).toLong() * 120 * minute)
}

private fun axisDuration(milliseconds: Long): String {
    val minutes = milliseconds / 60_000
    return if (minutes >= 60 && minutes % 60 == 0L) "${minutes / 60}h" else "${minutes}m"
}

internal class ShareStrip(
    private val style: ScreenStyle,
    private val amounts: List<Long>,
    private val colors: List<Int> = amounts.indices.map { colorFor(style, amounts, it) },
    private val select: (Int) -> Unit = {}
) : View(style.activity) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val total = amounts.sum()

    init {
        minimumHeight = style.dp(48)
        isClickable = true
        isFocusable = true
        contentDescription = "App time distribution. App names and times follow below."
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(suggestedMinimumHeight, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (total <= 0) return
        var accounted = 0L
        val gap = style.dp(2).toFloat()
        amounts.forEachIndexed { index, value ->
            val start = width * (accounted.toDouble() / total).toFloat()
            accounted += value
            val end = width * (accounted.toDouble() / total).toFloat()
            if (end <= start) return@forEachIndexed
            paint.color = colors[index]
            val right = end - minOf(gap, (end - start) * .18f)
            val radius = minOf(style.dp(2).toFloat(), (right - start) / 2)
            canvas.drawRoundRect(start, 0f, right, height.toFloat(), radius, radius, paint)
        }
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.action == android.view.MotionEvent.ACTION_UP && total > 0 && width > 0) {
            val point = event.x.coerceIn(0f, width.toFloat()) / width * total
            var end = 0L
            val index = amounts.indexOfFirst { end += it; point < end }.coerceAtLeast(0)
            select(index)
            performClick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    companion object {
        private val neutrals = listOf(0xFF888A7C.toInt(), 0xFFB8BAAA.toInt(), 0xFFD6D7C9.toInt(), 0xFF6C6E60.toInt())

        fun colorFor(style: ScreenStyle, amounts: List<Long>, index: Int): Int =
            if (index == amounts.indices.maxByOrNull { amounts[it] }) style.accent else neutrals[index % neutrals.size]
    }
}
