package com.reniyas.justonemore

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

internal class ScreenStyle(val context: Context) {
    val dark = context.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val background = tone("#F5F4EE", "#191B18")
    val surface = tone("#E8E8DC", "#292D26")
    val ink = tone("#191B18", "#F5F4EE")
    val muted = tone("#55594E", "#BEC1B3")
    val edge = tone("#D3D5CA", "#43473D")
    val accent = Color.parseColor("#DBFA42")
    val accentInk = Color.parseColor("#191B18")
    val panel = tone("#FFFFFF", "#191B18")
    val panelInk = tone("#191B18", "#F5F4EE")
    val panelMuted = tone("#55594E", "#D6D7C9")
    val panelAccent = tone("#191B18", "#DBFA42")
    val bar = tone("#A3A695", "#818574")
    val numeric = context.resources.getFont(R.font.ibm_plex_mono)
    private val base = context.resources.getFont(R.font.space_grotesk)
    private val regular = Typeface.create(base, 400, false)
    private val strong = Typeface.create(base, 600, false)

    private fun tone(light: String, night: String) = Color.parseColor(if (dark) night else light)
    fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()

    fun text(value: CharSequence, size: Float, color: Int = ink, bold: Boolean = false, mono: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = if (mono) numeric else if (bold) strong else regular
            includeFontPadding = false
        }

    fun button(label: String, filled: Boolean = false, outlined: Boolean = false, action: () -> Unit) =
        Button(context).apply {
            text = label
            isAllCaps = false
            minHeight = dp(48)
            minimumHeight = dp(48)
            minWidth = 0
            minimumWidth = 0
            textSize = 14f
            letterSpacing = 0f
            typeface = strong
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setTextColor(if (filled) accentInk else ink)
            stateListAnimator = null
            background = when {
                filled -> ripple(accent, 12)
                outlined -> ripple(panel, 12, edge)
                else -> ripple(surface, 12)
            }
            setOnClickListener { action() }
        }

    fun iconButton(icon: Int, label: String, action: () -> Unit) =
        ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            background = ripple(surface, 12)
            scaleType = ImageView.ScaleType.CENTER
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(ink)
            contentDescription = label
            setOnClickListener { action() }
        }

    fun icon(resource: Int, size: Int = 24, color: Int = ink) =
        ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
            setImageResource(resource)
            imageTintList = ColorStateList.valueOf(color)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    fun vertical() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun horizontal() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun rounded(fill: Int, radius: Int, outline: Int? = null, strokeDp: Int = 1) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (outline != null) setStroke(dp(strokeDp), outline)
    }

    fun ripple(fill: Int, radius: Int, outline: Int? = null, strokeDp: Int = 1) = RippleDrawable(
        ColorStateList.valueOf(if (dark) 0x22FFFFFF else 0x22191B18),
        rounded(fill, radius, outline, strokeDp),
        rounded(Color.WHITE, radius)
    )

    fun add(parent: LinearLayout, child: View, above: Int = 0) {
        parent.addView(child, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(above) })
    }

    fun divide(parent: LinearLayout, above: Int = 0) {
        val rule = View(context).apply { setBackgroundColor(edge) }
        parent.addView(rule, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(above) })
    }
}
