package com.reniyas.justonemore

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.View

class CapBlockActivity : Activity() {
    private var session: CapPromptSpec? = null
    private var backCallback: android.window.OnBackInvokedCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val current = activeSpec
        if (current == null || current.kind == null) {
            finishWithoutAnimation()
            return
        }
        session = current
        activeActivity = this
        configureEdgeToEdge()
        val view = CapPromptView.build(this, current, handleBackKey = false)
        if (view == null) {
            finishWithoutAnimation()
            return
        }
        setContentView(view)
        if (Build.VERSION.SDK_INT >= 33) {
            val callback = android.window.OnBackInvokedCallback { handleBack(current) }
            backCallback = callback
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                callback
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun configureEdgeToEdge() {
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val current = activeSpec
        if (current == null) {
            finishWithoutAnimation()
            return
        }
        session = current
        activeActivity = this
        CapPromptView.build(this, current, handleBackKey = false)?.let(::setContentView)
    }

    override fun onResume() {
        super.onResume()
        launching = false
        visibleNow = true
        onDisplayed?.invoke()
    }

    override fun onPause() {
        visibleNow = false
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        val current = session
        if (!isChangingConfigurations && !isFinishing && current != null && activeSpec === current) {
            val callback = onLeft
            activeSpec = null
            onDisplayed = null
            onLeft = null
            visibleNow = false
            launching = false
            if (activeActivity === this) activeActivity = null
            callback?.invoke()
            finishWithoutAnimation()
        }
    }

    @android.annotation.SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        val current = session ?: return super.onBackPressed()
        handleBack(current)
    }

    override fun onDestroy() {
        visibleNow = false
        launching = false
        if (Build.VERSION.SDK_INT >= 33) {
            backCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
            backCallback = null
        }
        if (activeActivity === this) activeActivity = null
        super.onDestroy()
    }

    private fun handleBack(current: CapPromptSpec) {
        if (current.surfaceOnly && current.kind == CapKind.ITEMS) current.onExitSurface()
        else current.onExitApp()
    }

    @Suppress("DEPRECATION")
    private fun finishWithoutAnimation() {
        finish()
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        private var activeSpec: CapPromptSpec? = null
        private var activeActivity: CapBlockActivity? = null
        private var onDisplayed: (() -> Unit)? = null
        private var onLeft: (() -> Unit)? = null
        @Volatile
        private var visibleNow = false
        @Volatile
        private var launching = false

        val isShowing: Boolean
            get() = activeSpec != null && (visibleNow || activeActivity != null)

        val isLaunching: Boolean
            get() = activeSpec != null && launching

        internal val showingApp: TrackedApp?
            get() = activeSpec?.app

        @Suppress("DEPRECATION")
        internal fun show(
            context: Context,
            spec: CapPromptSpec,
            onShown: () -> Unit,
            onLeftApp: () -> Unit
        ) {
            val sig = spec.signature ?: return
            if (activeSpec?.signature == sig && (visibleNow || activeActivity != null || launching)) return
            activeSpec = spec
            onDisplayed = onShown
            onLeft = onLeftApp
            launching = true
            val intent = Intent(context, CapBlockActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            context.startActivity(intent)
        }

        fun dismiss() {
            activeSpec = null
            onDisplayed = null
            onLeft = null
            visibleNow = false
            launching = false
            activeActivity?.finishWithoutAnimation()
            activeActivity = null
        }
    }
}
