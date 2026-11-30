package com.reniyas.justonemore

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.text.NumberFormat

internal class CapOverlay(private val service: AccessibilityService) {
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var rootView: View? = null
    private var activeSignature: String? = null
    var showingApp: TrackedApp? = null
        private set

    val isShowing: Boolean
        get() = rootView != null

    fun show(
        app: TrackedApp,
        evaluation: CapEvaluation,
        surfaceOnly: Boolean,
        onExitSurface: () -> Unit,
        onExitApp: () -> Unit,
        onExtend: (CapKind) -> Unit,
        onUnlockToday: () -> Unit
    ) {
        val kind = evaluation.triggeredKind ?: return
        val progress = when (kind) {
            CapKind.ITEMS -> evaluation.itemProgress
            CapKind.TIME -> evaluation.timeProgress
        } ?: return
        val signature = "${app.name}:${kind.name}:${progress.limit}:$surfaceOnly"
        if (rootView != null && activeSignature == signature) return

        dismiss()

        val themed = themedContext(service)
        val style = ScreenStyle(themed)
        val numbers = NumberFormat.getIntegerInstance()
        val unit = app.capItemUnit() ?: "items"

        val title = when (kind) {
            CapKind.ITEMS -> "${numbers.format(progress.limit)} $unit reached"
            CapKind.TIME -> "${AppCaps.formatMinutes(progress.limit / 60_000L)} limit reached"
        }
        val subtitle = when (kind) {
            CapKind.ITEMS -> "${numbers.format(progress.used)} / ${numbers.format(progress.limit)} $unit today"
            CapKind.TIME -> "${duration(progress.used)} / ${AppCaps.formatMinutes(progress.limit / 60_000L)} today"
        }
        val explanation = if (surfaceOnly && kind == CapKind.ITEMS) {
            app.surfaceOnlyOverlayNote()
        } else {
            "${app.title} is paused for today unless you extend or unlock it."
        }
        val extendLabel = when (kind) {
            CapKind.ITEMS -> "Extend +${AppCaps.ITEM_EXTENSION_STEP} $unit"
            CapKind.TIME -> "Extend +${AppCaps.TIME_EXTENSION_MINUTES} min"
        }

        val cardBg = Color.parseColor("#191B18")
        val cardInk = Color.parseColor("#F5F4EE")
        val cardMuted = Color.parseColor("#D6D7C9")
        val cardEdge = Color.parseColor("#43473D")

        val backdrop = FrameLayout(themed).apply {
            setBackgroundColor(Color.argb(228, 18, 20, 17))
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    if (surfaceOnly && kind == CapKind.ITEMS) onExitSurface() else onExitApp()
                    true
                } else {
                    false
                }
            }
        }

        val card = style.vertical().apply {
            background = style.rounded(cardBg, 22, cardEdge)
            setPadding(style.dp(22), style.dp(22), style.dp(22), style.dp(22))
        }

        fun renderMainActions() {
            card.removeAllViews()
            val header = style.horizontal()
            app.iconResource?.let { res ->
                header.addView(style.icon(res, 22, cardInk).apply {
                    (layoutParams as LinearLayout.LayoutParams).marginEnd = style.dp(10)
                })
            }
            val headerTitle = if (surfaceOnly && kind == CapKind.ITEMS) app.reportTitle else app.title
            header.addView(style.text(headerTitle, 16f, cardMuted, bold = true))
            style.add(card, header)

            style.add(card, style.text(title, 26f, cardInk, bold = true), 14)
            style.add(card, style.text(subtitle, 15f, style.accent, mono = true), 8)
            style.add(card, style.text(explanation, 15f, cardMuted), 10)

            if (surfaceOnly && kind == CapKind.ITEMS) {
                style.add(card, style.button("Leave ${app.counter?.surfaceLabel ?: "feed"}", filled = true) {
                    onExitSurface()
                }, 18)
                style.add(card, darkSecondaryButton(style, "Exit ${app.title}", cardInk) {
                    onExitApp()
                }, 10)
            } else {
                style.add(card, style.button("Exit ${app.title}", filled = true) {
                    onExitApp()
                }, 18)
            }

            style.add(card, darkSecondaryButton(style, extendLabel, cardInk) {
                onExtend(kind)
            }, 10)

            style.add(card, subtleTextButton(style, "Unlock for today", cardMuted) {
                card.removeAllViews()
                style.add(card, style.text("Unlock for today?", 22f, cardInk, bold = true))
                style.add(
                    card,
                    style.text(
                        "Your daily limit for ${app.title} will stay off until midnight.",
                        15f,
                        cardMuted
                    ),
                    10
                )
                style.add(card, style.button("Confirm unlock today", filled = true) {
                    onUnlockToday()
                }, 18)
                style.add(card, darkSecondaryButton(style, "Keep limit", cardInk) {
                    renderMainActions()
                }, 10)
            }, 8)
        }

        renderMainActions()

        val maxCardWidth = minOf(
            themed.resources.displayMetrics.widthPixels - style.dp(36),
            style.dp(380)
        )
        backdrop.addView(
            card,
            FrameLayout.LayoutParams(maxCardWidth, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        try {
            windowManager?.addView(backdrop, params)
            backdrop.requestFocus()
            rootView = backdrop
            activeSignature = signature
            showingApp = app
        } catch (failure: RuntimeException) {
            android.util.Log.w("CapOverlay", "Could not show cap overlay", failure)
            rootView = null
            activeSignature = null
            showingApp = null
        }
    }

    fun dismiss() {
        val view = rootView ?: return
        rootView = null
        activeSignature = null
        showingApp = null
        try {
            windowManager?.removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
            // Already removed by WindowManager.
        }
    }

    private fun darkSecondaryButton(style: ScreenStyle, label: String, textColor: Int, action: () -> Unit) =
        style.button(label, filled = false, action = action).apply {
            setTextColor(textColor)
            background = style.ripple(Color.parseColor("#2B2F27"), 12)
        }

    private fun subtleTextButton(style: ScreenStyle, label: String, textColor: Int, action: () -> Unit) =
        style.button(label, filled = false, action = action).apply {
            setTextColor(textColor)
            background = style.ripple(Color.TRANSPARENT, 12)
        }

    private fun themedContext(base: Context): Context {
        val mode = when (TrackingSettings(base).theme) {
            AppTheme.SYSTEM -> null
            AppTheme.LIGHT -> Configuration.UI_MODE_NIGHT_NO
            AppTheme.DARK -> Configuration.UI_MODE_NIGHT_YES
        }
        return if (mode == null) base else {
            base.createConfigurationContext(Configuration().apply {
                uiMode = (base.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
            })
        }
    }
}
