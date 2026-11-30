package com.reniyas.justonemore

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast

class PaymentPauseTileService : TileService() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        if (ContentTrackingService.isServiceEnabled(this)) {
            if (ContentTrackingService.pauseForPayment(this)) {
                applyTileState(enabled = false, pausedForPay = true)
                handler.postDelayed({ syncTile() }, 400L)
                Toast.makeText(
                    this,
                    "Activity counts paused for payment.",
                    Toast.LENGTH_SHORT
                ).show()
                return
            }
        }
        openAccessibilitySettings()
    }

    private fun syncTile() {
        val enabled = ContentTrackingService.isServiceEnabled(this)
        val pausedForPay = !enabled && TrackingSettings(this).pausedForPayment
        applyTileState(enabled = enabled, pausedForPay = pausedForPay)
    }

    private fun applyTileState(enabled: Boolean, pausedForPay: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(
            if (pausedForPay) R.string.payment_tile_paused_label else R.string.payment_tile_label
        )
        tile.icon = Icon.createWithResource(this, R.drawable.ic_payment_tile)
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                enabled -> "Tap to pause"
                pausedForPay -> "Tap to re-enable"
                else -> "Counts off"
            }
        }
        tile.updateTile()
    }

    @Suppress("DEPRECATION")
    private fun openAccessibilitySettings() {
        val intent = accessibilitySettingsIntent(this)
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(
                this,
                4901,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pending)
        } else {
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        fun requestRefresh(context: Context) {
            requestListeningState(
                context.applicationContext,
                ComponentName(context, PaymentPauseTileService::class.java)
            )
        }
    }
}
