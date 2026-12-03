package com.reniyas.justonemore

import android.content.Context

internal object FeedServiceControl {
    fun isEnabled(context: Context): Boolean = false

    fun pauseForPayment(context: Context): Boolean = false

    fun requestAddPaymentTile(context: Context, onResult: (String) -> Unit) = Unit

    fun refreshPaymentTile(context: Context) = Unit
}
