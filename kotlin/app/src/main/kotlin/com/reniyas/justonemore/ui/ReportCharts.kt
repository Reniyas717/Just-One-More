package com.reniyas.justonemore

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import kotlin.math.abs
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
    private val days: List<DayUsage>,
    private val itemUnit: String? = null
) : View(style.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = this@WeekChart.style.regular
        fontFeatureSettings = "tnum"
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = this@WeekChart.style.dp(11).toFloat()
    }
    private val dayName = DateTimeFormatter.ofPattern("EEE")
    private val fullDay = DateTimeFormatter.ofPattern("EEEE, MMM d")
    private val shortDate = DateTimeFormatter.ofPattern("EEE, MMM d")
    private val numbers = NumberFormat.getIntegerInstance()
    private val topValue = chartUpperBound(days.maxOfOrNull { it.milliseconds ?: 0L } ?: 0L)
    private val touchSlop = ViewConfiguration.get(style.context).scaledTouchSlop
    private var selectedIndex: Int? = null
    private var lastXStart = 0f
    private var lastSlot = 0f
    private var downX = 0f
    private var downY = 0f
    private var moved = false

    init {
        minimumHeight = style.dp(192)
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        updateAccessibilityDescription()
    }

    fun selectDay(index: Int?) {
        selectedIndex = index?.takeIf { it in days.indices }
        updateAccessibilityDescription()
        invalidate()
    }

    private fun updateAccessibilityDescription() {
        val baseText = days.joinToString(". ") { entry ->
            val timePart = entry.milliseconds?.let(::duration) ?: "no recorded time"
            val itemPart = if (itemUnit != null && entry.seen > 0L) ", ${numbers.format(entry.seen)} $itemUnit" else ""
            "${entry.day.format(fullDay)}, $timePart$itemPart"
        }
        val active = selectedIndex?.let { idx ->
            val e = days[idx]
            "Selected: ${e.day.format(fullDay)}, ${e.milliseconds?.let(::duration) ?: "no time"}. "
        }.orEmpty()
        contentDescription = "$active$baseText Tap any day bar to see details."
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
        lastXStart = xStart
        lastSlot = slot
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
        val barTops = FloatArray(days.size) { base }
        val activeIdx = selectedIndex
        days.forEachIndexed { index, entry ->
            val center = xStart + slot * (index + .5f)
            val measured = entry.milliseconds
            val isHighlighted = if (activeIdx != null) index == activeIdx else index == days.lastIndex
            if (measured != null && measured > 0) {
                val barTop = base - (base - yTop) * (measured.toDouble() / topValue).toFloat()
                barTops[index] = barTop
                val radius = minOf(dp(3).toFloat(), (base - barTop) / 2)
                paint.color = if (isHighlighted) style.accent else style.bar
                paint.alpha = if (activeIdx != null && !isHighlighted) 140 else 255
                canvas.drawRoundRect(center - half, barTop, center + half, base, radius, radius, paint)
                paint.alpha = 255
            } else {
                val markY = if (measured == null) base - dp(4) else base
                barTops[index] = markY
                paint.color = when {
                    isHighlighted -> style.accent
                    measured == null -> style.edge
                    else -> style.muted
                }
                val markHalf = if (measured == null && !isHighlighted) half * .45f else half
                canvas.drawLine(center - markHalf, markY, center + markHalf, markY, paint)
            }
            paint.color = if (isHighlighted) style.ink else style.muted
            paint.textAlign = Paint.Align.CENTER
            val day = if (index == days.lastIndex) "Today" else entry.day.format(dayName)
            val dayWidth = paint.measureText(day)
            if (dayWidth > slot - dp(2)) paint.textSize *= (slot - dp(2)).coerceAtLeast(1f) / dayWidth
            canvas.drawText(day, center, base + dp(20), paint)
            paint.textSize = labelSize
        }

        if (activeIdx != null && activeIdx in days.indices) {
            val center = xStart + slot * (activeIdx + .5f)
            drawDayTooltip(canvas, activeIdx, center, half, barTops[activeIdx], base)
        }
    }

    private fun drawDayTooltip(
        canvas: Canvas,
        index: Int,
        center: Float,
        barHalf: Float,
        barTop: Float,
        base: Float
    ) {
        val dp = style::dp
        val entry = days[index]
        val dateText = if (index == days.lastIndex) "Today, ${entry.day.format(DateTimeFormatter.ofPattern("MMM d"))}"
        else entry.day.format(shortDate)

        val timeText = entry.milliseconds?.takeIf { it > 0L }?.let(::duration) ?: "No recorded time"
        val metricLine = if (itemUnit != null && (entry.seen > 0L || (entry.milliseconds ?: 0L) > 0L)) {
            "$timeText • ${numbers.format(entry.seen)} $itemUnit"
        } else {
            timeText
        }
        val likesLine = if (entry.likes > 0L) "${numbers.format(entry.likes)} likes" else null

        titlePaint.textSize = dp(11).toFloat()
        titlePaint.isFakeBoldText = true
        paint.textSize = dp(11).toFloat()
        paint.isFakeBoldText = true

        val maxW = maxOf(
            titlePaint.measureText(dateText),
            paint.measureText(metricLine),
            likesLine?.let { paint.measureText(it) } ?: 0f
        )
        val padH = dp(10).toFloat()
        val padV = dp(7).toFloat()
        val boxW = maxW + padH * 2f
        val lineGap = dp(4).toFloat()
        val boxH = padV * 2f + dp(12) + dp(13) + lineGap + if (likesLine != null) dp(12) + lineGap else 0f
        val caret = dp(6).toFloat()
        val margin = dp(4).toFloat()

        val fitsAbove = barTop - boxH - caret - dp(4) >= dp(2)
        val boxLeft: Float
        val boxTop: Float
        if (fitsAbove) {
            boxTop = (barTop - boxH - caret - dp(4)).coerceAtLeast(dp(2).toFloat())
            boxLeft = (center - boxW / 2f).coerceIn(margin, (width - boxW - margin).coerceAtLeast(margin))
        } else {
            boxTop = barTop.coerceIn(dp(4).toFloat(), (base - boxH - dp(4)).coerceAtLeast(dp(4).toFloat()))
            val placeLeft = center > width * 0.5f
            boxLeft = if (placeLeft) {
                (center - barHalf - caret - dp(4) - boxW).coerceAtLeast(margin)
            } else {
                (center + barHalf + caret + dp(4)).coerceAtMost((width - boxW - margin).coerceAtLeast(margin))
            }
        }

        val radius = dp(10).toFloat()
        paint.style = Paint.Style.FILL
        paint.color = style.panel
        canvas.drawRoundRect(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH, radius, radius, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1).toFloat()
        paint.color = if (style.dark) style.accent else style.edge
        canvas.drawRoundRect(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH, radius, radius, paint)
        paint.style = Paint.Style.FILL

        if (fitsAbove) {
            val pointerX = center.coerceIn(boxLeft + dp(12), boxLeft + boxW - dp(12))
            val tri = Path().apply {
                moveTo(pointerX - caret, boxTop + boxH - dp(1))
                lineTo(pointerX + caret, boxTop + boxH - dp(1))
                lineTo(pointerX, boxTop + boxH + caret)
                close()
            }
            paint.color = style.panel
            canvas.drawPath(tri, paint)
            paint.style = Paint.Style.STROKE
            paint.color = if (style.dark) style.accent else style.edge
            canvas.drawLine(pointerX - caret, boxTop + boxH, pointerX, boxTop + boxH + caret, paint)
            canvas.drawLine(pointerX + caret, boxTop + boxH, pointerX, boxTop + boxH + caret, paint)
            paint.style = Paint.Style.FILL
        }

        var textY = boxTop + padV + dp(10)
        titlePaint.color = style.panelInk
        titlePaint.textAlign = Paint.Align.LEFT
        canvas.drawText(dateText, boxLeft + padH, textY, titlePaint)

        textY += lineGap + dp(12)
        paint.color = style.panelAccent
        paint.textAlign = Paint.Align.LEFT
        canvas.drawText(metricLine, boxLeft + padH, textY, paint)

        if (likesLine != null) {
            textY += lineGap + dp(11)
            paint.isFakeBoldText = false
            paint.color = style.panelMuted
            canvas.drawText(likesLine, boxLeft + padH, textY, paint)
        }
        paint.isFakeBoldText = false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (days.isEmpty()) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                moved = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) {
                    moved = true
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!moved && lastSlot > 0f && event.x >= lastXStart - style.dp(8)) {
                    val idx = ((event.x - lastXStart) / lastSlot).toInt().coerceIn(0, days.lastIndex)
                    selectDay(if (selectedIndex == idx) null else idx)
                    performClick()
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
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
) : View(style.context) {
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
        private val neutrals = listOf(0xFF57758C.toInt(), 0xFF86ACC8.toInt(), 0xFFB8D2E7.toInt(), 0xFF6D8191.toInt())

        fun colorFor(style: ScreenStyle, amounts: List<Long>, index: Int): Int =
            if (index == amounts.indices.maxByOrNull { amounts[it] }) style.accent else neutrals[index % neutrals.size]
    }
}
