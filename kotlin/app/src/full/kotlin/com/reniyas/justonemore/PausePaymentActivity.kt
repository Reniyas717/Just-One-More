package com.reniyas.justonemore

import android.app.Activity
import android.os.Bundle
import android.widget.Toast

class PausePaymentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ContentTrackingService.isServiceEnabled(this) &&
            ContentTrackingService.pauseForPayment(this)
        ) {
            Toast.makeText(this, "Activity counts paused for payment.", Toast.LENGTH_SHORT).show()
        } else {
            startActivity(accessibilitySettingsIntent(this))
        }
        finish()
    }
}
