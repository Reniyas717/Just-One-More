package com.reniyas.justonemore

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

class GroupsActivity : Activity() {
    private lateinit var style: ScreenStyle
    private lateinit var root: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private lateinit var controller: GroupsViewController

    override fun attachBaseContext(base: Context) {
        val mode = when (TrackingSettings(base).theme) {
            AppTheme.SYSTEM -> null
            AppTheme.LIGHT -> Configuration.UI_MODE_NIGHT_NO
            AppTheme.DARK -> Configuration.UI_MODE_NIGHT_YES
        }
        val context = if (mode == null) base else {
            base.createConfigurationContext(Configuration().apply {
                uiMode = (base.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
            })
        }
        super.attachBaseContext(context)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        style = ScreenStyle(this)
        configureSystemBars()
        initShell()
        controller = GroupsViewController(this, style, ::render)
        render(false)
    }

    override fun onResume() {
        super.onResume()
        controller.start()
        render(true)
    }

    override fun onPause() {
        controller.stop()
        super.onPause()
    }

    override fun onDestroy() {
        controller.destroy()
        super.onDestroy()
    }

    @android.annotation.SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (!controller.closeDetail()) super.onBackPressed()
    }

    @Suppress("DEPRECATION")
    private fun configureSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            val light = if (style.dark) 0 else
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or light
        }
    }

    @Suppress("DEPRECATION")
    private fun initShell() = with(style) {
        root = FrameLayout(this@GroupsActivity)
        scroll = ScrollView(this@GroupsActivity).apply {
            isFillViewport = true
            setBackgroundColor(style.background)
            clipToPadding = false
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                } else {
                    view.setPadding(
                        insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom
                    )
                }
                insets
            }
        }
        val container = FrameLayout(this@GroupsActivity)
        body = vertical().apply { setPadding(dp(22), dp(16), dp(22), dp(30)) }
        val width = minOf(dp(resources.configuration.screenWidthDp), dp(600))
        container.addView(body, FrameLayout.LayoutParams(width, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        scroll.addView(container)
        root.addView(scroll, 0, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        scroll.requestApplyInsets()
    }

    private fun render(keepScroll: Boolean = false): Unit = with(style) {
        val previousScroll = if (keepScroll) scroll.scrollY else 0
        body.removeAllViews()
        if (keepScroll && previousScroll > 0) scroll.post { scroll.scrollTo(0, previousScroll) }
        else if (!keepScroll) scroll.scrollTo(0, 0)

        if (!controller.hasOpenDetail) {
            val header = horizontal().apply {
                addView(iconButton(R.drawable.ic_arrow_left, "Back to Activity") { finish() })
                addView(text("Groups", 17f, bold = true), LinearLayout.LayoutParams(0, -2, 1f).apply {
                    marginStart = dp(10)
                })
            }
            add(body, header)
        }
        controller.renderInto(body, showTitleHeading = !controller.hasOpenDetail)
    }
}
