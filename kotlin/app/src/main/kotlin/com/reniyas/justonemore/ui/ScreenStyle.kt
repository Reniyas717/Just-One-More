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
    val background = tone(0xFFF3F5F7, 0xFF17181A)
    val surface = tone(0xFFE8EEF3, 0xFF29323A)
    val ink = tone(0xFF1B232C, 0xFFE8E9EB)
    val muted = tone(0xFF4D5C69, 0xFFA8ADB4)
    val edge = tone(0xFFCCD5DE, 0xFF373B40)
    val accent = tone(0xFF365D7C, 0xFF86ACC8)
    val accentInk = tone(0xFFFFFFFF, 0xFF1B232C)
    val panel = tone(0xFFFFFFFF, 0xFF202123)
    val panelInk = ink
    val panelMuted = muted
    val panelAccent = accent
    val bar = tone(0xFF658098, 0xFF57758C)
    val danger = tone(0xFFA33D39, 0xFFF08C84)
    val numeric = context.resources.getFont(R.font.ibm_plex_mono)
    private val base = context.resources.getFont(R.font.space_grotesk)
    private val regular = Typeface.create(base, 400, false)
    private val strong = Typeface.create(base, 600, false)

    private fun tone(light: Long, night: Long) = (if (dark) night else light).toInt()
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
        ColorStateList.valueOf(if (dark) 0x22FFFFFF else 0x221B232C),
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
