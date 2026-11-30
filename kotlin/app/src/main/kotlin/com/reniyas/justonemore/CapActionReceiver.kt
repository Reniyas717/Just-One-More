package com.reniyas.justonemore

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.time.LocalDate

class CapActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_EXTEND) return
        val app = TrackedApp.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_APP) } ?: return
        val kind = CapKind.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_KIND) } ?: return
        val settings = TrackingSettings(context)
        val today = LocalDate.now()
        when (kind) {
            CapKind.ITEMS -> settings.addItemBonus(app, AppCaps.ITEM_EXTENSION_STEP, today)
            CapKind.TIME -> settings.addTimeBonusMinutes(app, AppCaps.TIME_EXTENSION_MINUTES, today)
        }
        CapNotifier.cancel(context, app, kind)
    }

    companion object {
        const val ACTION_EXTEND = "com.reniyas.justonemore.ACTION_EXTEND_CAP"
        const val EXTRA_APP = "app"
        const val EXTRA_KIND = "kind"
    }
}
