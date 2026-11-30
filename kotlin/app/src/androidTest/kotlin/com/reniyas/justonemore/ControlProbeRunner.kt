package com.reniyas.justonemore

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.os.Bundle
import java.util.ArrayDeque

/** Reads control identifiers without waiting for video playback to become idle. */
class ControlProbeRunner : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val root = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).rootInActiveWindow
        val app = TrackedApp.forPackage(root?.packageName)
        if (root == null || app?.counter == null) {
            finish(Activity.RESULT_CANCELED, Bundle())
            return
        }
        val queue = ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
        val ids = sortedSetOf<String>()
        queue.add(root)
        var inspected = 0
        while (queue.isNotEmpty() && inspected++ < 500) {
            val node = queue.removeFirst()
            val id = node.viewIdResourceName.orEmpty()
            if (node.isVisibleToUser && id.matches(Regex("[a-zA-Z0-9_.:/]+"))) ids.add(id)
            for (index in 0 until node.childCount) {
                if (inspected + queue.size >= 500) break
                node.getChild(index)?.let(queue::addLast)
            }
        }
        finish(Activity.RESULT_OK, Bundle().apply { putString("stream", ids.joinToString("\n")) })
    }
}
