package com.reniyas.justonemore

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build

internal object FeedServiceControl {
    fun isEnabled(context: Context): Boolean = ContentTrackingService.isServiceEnabled(context)

    fun pauseForPayment(context: Context): Boolean =
        ContentTrackingService.pauseForPayment(context)

    fun requestAddPaymentTile(context: Context, onResult: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) return
        val statusBar = context.getSystemService(StatusBarManager::class.java) ?: return
        val component = ComponentName(context, PaymentPauseTileService::class.java)
        statusBar.requestAddTileService(
            component,
            context.getString(R.string.payment_tile_label),
            Icon.createWithResource(context, R.drawable.ic_payment_tile),
            context.mainExecutor
        ) { result ->
            val message = when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                    "Quick Settings tile added. Swipe down twice to find Pause for pay on the last tile page."
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    "Pause for pay is already in your Quick Settings tiles (check the last page or Edit)."
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED ->
                    "Tile was not added. You can also add Pause for pay from Quick Settings Edit."
                else ->
                    "Add Pause for pay from Quick Settings Edit if the prompt didn't appear."
            }
            onResult(message)
        }
    }

    fun refreshPaymentTile(context: Context) {
        PaymentPauseTileService.requestRefresh(context)
    }
}
