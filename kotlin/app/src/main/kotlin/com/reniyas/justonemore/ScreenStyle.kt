package com.reniyas.justonemore

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

internal class ScreenStyle(private val activity: Activity) {
    private val dark = activity.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val background = tone("#F6F5EF", "#141A17")
    val surface = tone("#FFFFFF", "#1F2822")
    val ink = tone("#1E2822", "#EEF4EB")
    val muted = tone("#496053", "#B5C7B9")
    val edge = tone("#D4DED3", "#43564A")
    val accent = tone("#226347", "#A6D4B5")
    val accentInk = tone("#FFFFFF", "#113322")
    val selected = tone("#DFEBE1", "#2C4436")

    private fun tone(light: String, night: String) = Color.parseColor(if (dark) night else light)
    fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()

    fun text(value: CharSequence, size: Float, color: Int = ink, bold: Boolean = false) =
        TextView(activity).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
            includeFontPadding = false
        }

    fun button(label: String, filled: Boolean = false, checked: Boolean = false, action: () -> Unit) =
        android.widget.Button(activity).apply {
            text = label
            isAllCaps = false
            minHeight = dp(48)
            minimumHeight = dp(48)
            minWidth = 0
            minimumWidth = 0
            textSize = 14f
            letterSpacing = 0f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setTextColor(if (filled) accentInk else ink)
            stateListAnimator = null
            val fill = when {
                filled -> accent
                checked -> selected
                else -> surface
            }
            val outline = if (filled || checked) null else edge
            background = RippleDrawable(
                ColorStateList.valueOf(if (filled) 0x25777777 else 0x22708075),
                rounded(fill, 12, outline),
                rounded(Color.WHITE, 12)
            )
            isSelected = checked
            setOnClickListener { action() }
        }

    fun vertical() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    fun horizontal() = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun rounded(fill: Int, radius: Int, outline: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (outline != null) setStroke(dp(1), outline)
    }

    fun add(parent: LinearLayout, child: View, above: Int = 0) {
        parent.addView(child, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(above) })
    }

    fun divide(parent: LinearLayout, above: Int = 0) {
        val rule = View(activity).apply { setBackgroundColor(edge) }
        parent.addView(rule, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(above) })
    }

    fun balanced(parent: LinearLayout, first: View, second: View) {
        parent.addView(first, LinearLayout.LayoutParams(0, -2, 1f))
        parent.addView(second, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
    }
}
