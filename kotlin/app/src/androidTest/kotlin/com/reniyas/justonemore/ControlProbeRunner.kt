package com.reniyas.justonemore

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.os.Bundle
import java.util.ArrayDeque

/** Reads control identifiers without waiting for video playback to become idle. */
internal object ControlProbe {
    fun inspect(instrumentation: Instrumentation) = with(instrumentation) {
        val automation = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        var root = automation.rootInActiveWindow
        repeat(10) {
            if (root == null) {
                Thread.sleep(100)
                root = automation.rootInActiveWindow
            }
        }
        val snapshot = root
        val app = TrackedApp.forPackage(snapshot?.packageName)
        if (snapshot == null || app?.counter == null) {
            finish(Activity.RESULT_CANCELED, Bundle())
            return@with
        }
        val queue = ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
        val ids = sortedSetOf<String>()
        queue.add(snapshot)
        var inspected = 0
        while (queue.isNotEmpty() && inspected++ < 500) {
            val node = queue.removeFirst()
            val id = node.viewIdResourceName.orEmpty()
            val description = node.contentDescription?.toString()?.lowercase().orEmpty()
            val state = if (android.os.Build.VERSION.SDK_INT >= 30) node.stateDescription?.toString()?.lowercase().orEmpty() else ""
            val actions = node.actionList.map { it.label?.toString()?.lowercase().orEmpty() }
            val votePattern = Regex("up.?vot|down.?vot|vote")
            if (votePattern.containsMatchIn(description) || votePattern.containsMatchIn(state) || actions.any(votePattern::containsMatchIn)) {
                val vocabulary = setOf("upvote", "upvoted", "up", "vote", "voted", "selected", "not", "button", "remove", "pressed", "positive", "negative", "downvoted", "checked", "on", "off")
                val words = Regex("[a-z]+").findAll(description).map { it.value }.filter { it in vocabulary }.toSet()
                val states = Regex("[a-z]+").findAll(state).map { it.value }.filter { it in vocabulary }.toSet()
                val actionWords = actions.flatMap { Regex("[a-z]+").findAll(it).map { it.value }.filter { it in vocabulary }.toList() }.toSet()
                ids.add("vote action labels=${actions.filter { it.length < 48 && votePattern.containsMatchIn(it) }}")
                ids.add("vote semantics description=$words state=$states actions=$actionWords customActions=${node.actionList.count { it.id > 0x01000000 }} clickable=${node.isClickable}")
                ids.add("vote-control id=$id selected=${node.isSelected} checked=${node.isChecked} descUpvoted=${description.contains("upvoted")} stateUpvoted=${state.contains("upvoted")} actionRemove=${actions.any { it.contains("remove upvote") }}")
            }
            if (id.endsWith("like_button") || description == "like" || description == "liked" || description == "unlike" || description == "undo like") {
                val r = android.graphics.Rect().also(node::getBoundsInScreen)
                ids.add("like-control id=$id click=${node.isClickable} sel=${node.isSelected} chk=${node.isChecked} desc=[$description] state=[$state] actions=${actions.filter { it.isNotBlank() && it.length < 40 }} bounds=${r.left},${r.top},${r.right},${r.bottom}")
            }
            if (node.isVisibleToUser && id.matches(Regex("[a-zA-Z0-9_.:/]+"))) ids.add(id)
            for (index in 0 until node.childCount) {
                if (inspected + queue.size >= 500) break
                node.getChild(index)?.let(queue::addLast)
            }
        }
        finish(Activity.RESULT_OK, Bundle().apply { putString("stream", ids.joinToString("\n")) })
    }
}
