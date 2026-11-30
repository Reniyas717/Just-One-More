package com.reniyas.justonemore

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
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
            activeSpec = null
            onLeft?.invoke()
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

        val isShowing: Boolean
            get() = activeSpec != null && (visibleNow || activeActivity != null)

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
            if (activeSpec?.signature == sig && (visibleNow || activeActivity != null)) return
            activeSpec = spec
            onDisplayed = onShown
            onLeft = onLeftApp
            val intent = Intent(context, CapBlockActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            context.startActivity(intent)
        }

        fun dismiss() {
            activeSpec = null
            onDisplayed = null
            onLeft = null
            visibleNow = false
            activeActivity?.finishWithoutAnimation()
            activeActivity = null
        }
    }
}
