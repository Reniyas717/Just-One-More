package com.reniyas.justonemore

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

internal enum class TutorialTarget {
    SETTINGS, USAGE, TRACKING, ACCESSIBILITY, FEED_HEADING, ITEMS, LIKES, INSTAGRAM, REPORT_HEADING,
    DATE_RANGE, APP_COLORS, DAILY_CHART, LIMITS, ALERTS, PREFERENCES, PAYMENT, UPDATES,
    GROUPS_TAB, GROUPS_HEADING, GROUP_CREATE, GROUP_JOIN, GROUP_INVITE, GROUP_EDIT, GROUP_FILTERS
}

internal enum class TutorialStep {
    START, SCREEN_TIME, FEED, ITEMS, LIKES, REPORT, OVERVIEW, DAILY_CHART, LIMITS, ALERTS,
    PREFERENCES, PAYMENT, UPDATES, GROUPS, GROUP_CREATE, GROUP_JOIN, GROUP_INVITE, GROUP_LEADERBOARD
}

internal class TutorialSpotlight(
    private val style: ScreenStyle,
    private val shell: LinearLayout,
    private val scroller: ScrollView,
    val step: TutorialStep,
    position: String,
    private val title: String,
    val message: String,
    val actionable: Boolean,
    private val activate: () -> Unit,
    skip: (() -> Unit)?,
    previous: (() -> Unit)?,
    next: Pair<String, () -> Unit>
) : FrameLayout(style.context), ViewTreeObserver.OnPreDrawListener {
    var target: View? = null
    private var revealedTarget: View? = null
    private val hole = RectF()
    private val previousHole = RectF()
    private val relative = IntArray(2)
    private val targetPosition = IntArray(2)
    private val viewport = Rect()
    private val visible = Rect()
    private val rootPosition = IntArray(2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Path()
    private val radius = style.dp(14).toFloat()
    private val priorAccessibility = shell.importantForAccessibility
    private val proxy = android.widget.Button(context).apply {
        background = null
        stateListAnimator = null
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        if (actionable) setOnClickListener { activate() } else isEnabled = false
        visibility = INVISIBLE
    }
    private val card = with(style) {
        ScrollView(context).apply {
            elevation = dp(6).toFloat()
            background = rounded(panel, 20, edge)
            clipToOutline = true
            isFillViewport = true
            addView(vertical().apply {
                setPadding(dp(18), dp(16), dp(18), dp(12))
                add(this, horizontal().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(position, 13f, panelAccent, bold = true),
                        LinearLayout.LayoutParams(0, -2, 1f))
                    if (skip != null) addView(button("Skip tutorial", outlined = true, action = skip))
                })
                add(this, text(title, 21f, panelInk, bold = true).apply {
                    isAccessibilityHeading = true
                    accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
                }, 6)
                add(this, text(message, 15f, panelMuted), 8)
                add(this, horizontal().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    if (previous != null) {
                        addView(button("Back", outlined = true, action = previous),
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                    }
                    addView(button(next.first, filled = true, action = next.second),
                        LinearLayout.LayoutParams(0, -2, 1f))
                }, 12)
            })
        }
    }

    init {
        setWillNotDraw(false)
        isClickable = true
        addView(proxy, LayoutParams(1, 1))
        addView(card, LayoutParams(-1, -2))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        shell.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        viewTreeObserver.addOnPreDrawListener(this)
        card.announceForAccessibility(title)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(this)
        shell.importantForAccessibility = priorAccessibility
        super.onDetachedFromWindow()
    }

    override fun onPreDraw(): Boolean {
        if (width <= 0 || height <= 0) return true
        val view = target?.takeIf { it.isAttachedToWindow && it.width > 0 }
        val targetLabel = if (step == TutorialStep.REPORT) TrackedApp.INSTAGRAM.reportTitle
            else view?.contentDescription ?: (view as? android.widget.TextView)?.text
        previousHole.set(hole)
        getLocationOnScreen(rootPosition)
        val inScroll = view?.isDescendantOf(scroller) == true
        viewport.set(0, 0, width, height)
        if (inScroll) {
            scroller.getLocationOnScreen(relative)
            viewport.top = maxOf(0, relative[1] - rootPosition[1] + scroller.paddingTop)
            viewport.bottom = minOf(height, relative[1] - rootPosition[1] + scroller.height)
        }
        if (view != null) {
            if (revealedTarget !== view && view.parent is LinearLayout &&
                (view.parent as LinearLayout).parent is android.widget.HorizontalScrollView
            ) view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
            view.getLocationOnScreen(targetPosition)
            if (inScroll && revealedTarget !== view) {
                val y = targetPosition[1] - rootPosition[1]
                val revealInset = style.dp(20)
                if (y < viewport.top + revealInset || y + view.height > viewport.bottom - revealInset) {
                    scroller.scrollBy(0, y - viewport.top - revealInset)
                    view.getLocationOnScreen(targetPosition)
                }
            }
            revealedTarget = view
            val x = targetPosition[0] - rootPosition[0]
            val y = targetPosition[1] - rootPosition[1]
            visible.set(x, y, x + view.width, y + view.height)
        } else {
            visible.setEmpty()
        }
        if (view != null && visible.intersect(viewport) && !visible.isEmpty) {
            hole.set(visible)
            hole.inset(-style.dp(2).toFloat(), -style.dp(2).toFloat())
            proxy.contentDescription = targetLabel
            proxy.isEnabled = proxy.hasOnClickListeners() && view.isEnabled
            proxy.visibility = VISIBLE
            proxy.translationX = visible.left.toFloat()
            proxy.translationY = visible.top.toFloat()
            size(proxy, visible.width(), visible.height())
        } else {
            hole.setEmpty()
            proxy.visibility = INVISIBLE
        }

        val margin = style.dp(16)
        val widthCap = minOf(width - 2 * margin, style.dp(440)).coerceAtLeast(1)
        val gap = style.dp(12)
        val top = scroller.paddingTop + margin
        val nav = shell.getChildAt(1)
        nav.getLocationOnScreen(relative)
        val bottom = if (relative[1] > rootPosition[1]) relative[1] - rootPosition[1] - margin else height - margin
        val above = (hole.top.toInt() - gap - top).coerceAtLeast(0)
        val below = (bottom - hole.bottom.toInt() - gap).coerceAtLeast(0)
        card.measure(MeasureSpec.makeMeasureSpec(widthCap, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec((bottom - top).coerceAtLeast(1), MeasureSpec.AT_MOST))
        val naturalHeight = card.measuredHeight
        val placeBelow = below >= naturalHeight || below >= above
        val available = if (hole.isEmpty) bottom - top else if (placeBelow) below else above
        val cardHeight = minOf(naturalHeight, available.coerceAtLeast(style.dp(48)))
        val y = if (hole.isEmpty) bottom - cardHeight else if (placeBelow) hole.bottom.toInt() + gap
            else hole.top.toInt() - gap - cardHeight
        card.translationX = (width - widthCap) / 2f
        card.translationY = y.coerceIn(top, maxOf(top, bottom - cardHeight)).toFloat()
        size(card, widthCap, cardHeight)
        if (hole != previousHole) invalidate()
        return true
    }

    private fun size(view: View, width: Int, height: Int) {
        if (view.width != width || view.height != height || view.left != 0 || view.top != 0) {
            view.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
        }
    }

    private fun View.isDescendantOf(ancestor: View): Boolean {
        var current = parent
        while (current is View) {
            if (current === ancestor) return true
            current = current.parent
        }
        return false
    }

    override fun onDraw(canvas: Canvas) {
        shade.rewind()
        shade.fillType = Path.FillType.EVEN_ODD
        shade.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        if (!hole.isEmpty) shade.addRoundRect(hole, radius, radius, Path.Direction.CW)
        paint.style = Paint.Style.FILL
        paint.color = 0xCC10120F.toInt()
        canvas.drawPath(shade, paint)
        if (!hole.isEmpty) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = style.dp(2).toFloat()
            paint.color = style.accent
            canvas.drawRoundRect(hole, radius, radius, paint)
        }
    }
}
