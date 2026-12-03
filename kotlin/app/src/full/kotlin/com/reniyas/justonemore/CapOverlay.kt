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

internal data class CapPromptSpec(
    val app: TrackedApp,
    val evaluation: CapEvaluation,
    val surfaceOnly: Boolean,
    val onExitSurface: () -> Unit,
    val onExitApp: () -> Unit,
    val onExtend: (CapKind) -> Unit,
    val onUnlockToday: () -> Unit
) {
    val kind: CapKind? get() = evaluation.triggeredKind

    val signature: String?
        get() {
            val activeKind = kind ?: return null
            val progress = when (activeKind) {
                CapKind.ITEMS -> evaluation.itemProgress
                CapKind.TIME -> evaluation.timeProgress
            } ?: return null
            return "${app.name}:${activeKind.name}:${progress.limit}:$surfaceOnly"
        }
}

internal object CapPromptView {
    fun build(
        baseContext: Context,
        spec: CapPromptSpec,
        handleBackKey: Boolean
    ): FrameLayout? {
        val kind = spec.kind ?: return null
        val progress = when (kind) {
            CapKind.ITEMS -> spec.evaluation.itemProgress
            CapKind.TIME -> spec.evaluation.timeProgress
        } ?: return null

        val themed = themedContext(baseContext)
        val style = ScreenStyle(themed)
        val numbers = NumberFormat.getIntegerInstance()
        val unit = spec.app.capItemUnit() ?: "scrolls"

        val title = when (kind) {
            CapKind.ITEMS -> "${numbers.format(progress.limit)} $unit reached"
            CapKind.TIME -> "${AppCaps.formatMinutes(progress.limit / 60_000L)} limit reached"
        }
        val subtitle = when (kind) {
            CapKind.ITEMS -> "${numbers.format(progress.used)} / ${numbers.format(progress.limit)} $unit today"
            CapKind.TIME -> "${duration(progress.used)} / ${AppCaps.formatMinutes(progress.limit / 60_000L)} today"
        }
        val explanation = if (spec.surfaceOnly && kind == CapKind.ITEMS) {
            spec.app.surfaceOnlyOverlayNote()
        } else {
            "${spec.app.title} is paused for today unless you extend or unlock it."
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
            if (handleBackKey) {
                setOnKeyListener { _, keyCode, event ->
                    if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                        if (spec.surfaceOnly && kind == CapKind.ITEMS) spec.onExitSurface() else spec.onExitApp()
                        true
                    } else {
                        false
                    }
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
            spec.app.iconResource?.let { res ->
                header.addView(style.icon(res, 22, cardInk).apply {
                    (layoutParams as LinearLayout.LayoutParams).marginEnd = style.dp(10)
                })
            }
            val headerTitle = if (spec.surfaceOnly && kind == CapKind.ITEMS) spec.app.reportTitle else spec.app.title
            header.addView(style.text(headerTitle, 16f, cardMuted, bold = true))
            style.add(card, header)

            style.add(card, style.text(title, 26f, cardInk, bold = true), 14)
            style.add(card, style.text(subtitle, 15f, style.accent, mono = true), 8)
            style.add(card, style.text(explanation, 15f, cardMuted), 10)

            if (spec.surfaceOnly && kind == CapKind.ITEMS) {
                style.add(card, style.button("Leave ${spec.app.counter?.surfaceLabel ?: "feed"}", filled = true) {
                    spec.onExitSurface()
                }, 18)
                style.add(card, darkSecondaryButton(style, "Exit ${spec.app.title}", cardInk) {
                    spec.onExitApp()
                }, 10)
            } else {
                style.add(card, style.button("Exit ${spec.app.title}", filled = true) {
                    spec.onExitApp()
                }, 18)
            }

            style.add(card, darkSecondaryButton(style, extendLabel, cardInk) {
                spec.onExtend(kind)
            }, 10)

            style.add(card, subtleTextButton(style, "Unlock for today", cardMuted) {
                card.removeAllViews()
                style.add(card, style.text("Unlock for today?", 22f, cardInk, bold = true))
                style.add(
                    card,
                    style.text(
                        "Your daily limit for ${spec.app.title} will stay off until midnight.",
                        15f,
                        cardMuted
                    ),
                    10
                )
                style.add(card, style.button("Confirm unlock today", filled = true) {
                    spec.onUnlockToday()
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
        return backdrop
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

internal class CapOverlay(private val service: AccessibilityService) {
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var rootView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var activeSignature: String? = null
    private var hiddenForShade = false
    private val baseFlags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
    var showingApp: TrackedApp? = null
        private set

    val isShowing: Boolean
        get() = rootView != null

    fun show(spec: CapPromptSpec, hiddenForShade: Boolean = false) {
        val signature = spec.signature ?: return
        if (rootView != null && activeSignature == signature) {
            setHiddenForShade(hiddenForShade)
            return
        }

        dismiss()

        val backdrop = CapPromptView.build(service, spec, handleBackKey = true) ?: return
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            if (hiddenForShade) shadeHiddenFlags() else baseFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }
        backdrop.visibility = if (hiddenForShade) View.INVISIBLE else View.VISIBLE

        try {
            windowManager?.addView(backdrop, params)
            if (!hiddenForShade) backdrop.requestFocus()
            rootView = backdrop
            layoutParams = params
            activeSignature = signature
            showingApp = spec.app
            this.hiddenForShade = hiddenForShade
        } catch (failure: RuntimeException) {
            android.util.Log.w("CapOverlay", "Could not show cap overlay", failure)
            rootView = null
            layoutParams = null
            activeSignature = null
            showingApp = null
            this.hiddenForShade = false
        }
    }

    fun setHiddenForShade(hidden: Boolean) {
        val view = rootView ?: return
        val params = layoutParams ?: return
        if (hiddenForShade == hidden) return
        hiddenForShade = hidden
        view.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        params.flags = if (hidden) shadeHiddenFlags() else baseFlags
        try {
            windowManager?.updateViewLayout(view, params)
            if (!hidden) view.requestFocus()
        } catch (_: IllegalArgumentException) {
            // View already detached.
        }
    }

    fun dismiss() {
        val view = rootView ?: return
        rootView = null
        layoutParams = null
        activeSignature = null
        showingApp = null
        hiddenForShade = false
        try {
            windowManager?.removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
            // Already removed by WindowManager.
        }
    }

    private fun shadeHiddenFlags(): Int =
        baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
}
