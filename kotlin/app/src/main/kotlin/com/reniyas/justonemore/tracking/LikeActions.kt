package com.reniyas.justonemore

import java.util.Locale

internal object LikeActions {
    private val likeControl = Regex("^(like|unlike|undo like|remove like|like this video)(?:[,.:] | )?(?:button|[0-9][0-9,.]* likes?)?$")
    private val voteControl = Regex("^(upvote|remove upvote)(?:[,.:] | )?(?:button|[0-9][0-9,.]* votes?)?$")
    private val fbLikeControl = Regex("^(?:like(?: button)?(?:[.,:] .*|\\s+button)?|unlike.*|remove (?:like|love|care|haha|wow|sad|angry) reaction.*|(?:you )?reacted(?: with)? (?:like|love|care|haha|wow|sad|angry).*)$")
    private val fbActiveLike = Regex("^(?:liked|unlike.*|remove (?:like|love|care|haha|wow|sad|angry) reaction.*|(?:you )?reacted(?: with)? (?:like|love|care|haha|wow|sad|angry).*)$")
    private val activeLike = setOf("liked", "unlike", "unlike button", "undo like", "undo like button", "remove like", "remove like button")
    private val activeVote = setOf("upvoted", "remove upvote", "remove upvote button", "undo upvote", "undo upvote button")
    private val instagramLikeCount = Regex("(?i)\\blike number is\\s+([0-9][0-9,]*)(?![0-9,km]|\\.[0-9])")

    fun isControl(app: TrackedApp, id: String, label: String, state: String): Boolean {
        val name = normalize(label)
        val selection = normalize(state)
        if (app == TrackedApp.REDDIT) {
            return id in setOf("upvote", "upvote_button", "post_upvote", "comment_upvote", "upvoteButton", "upvotebutton") ||
                voteControl.matches(name) || Regex("\\bupvotes?\\b").containsMatchIn(name) || name in activeVote || selection in activeVote || selection == "upvote"
        }
        if (app == TrackedApp.FACEBOOK) {
            return id in setOf("like", "like_button", "like_toggle_button", "like_count_button", "reaction_like", "feedback_like", "ufi_like", "ufi_reaction", "reaction_button") ||
                fbLikeControl.matches(name) || fbActiveLike.matches(selection) || selection == "like"
        }
        return id in setOf("like", "like_button", "like_toggle_button", "like_count_button", "reaction_like") ||
            likeControl.matches(name) || name in activeLike || selection in activeLike || selection == "like" ||
            name.startsWith("unlike ") || name.startsWith("undo like ")
    }

    fun isAdded(app: TrackedApp, label: String, state: String, selected: Boolean): Boolean {
        val active = if (app == TrackedApp.REDDIT) activeVote else activeLike
        val name = normalize(label)
        val selection = normalize(state)
        if (app == TrackedApp.FACEBOOK) {
            return selected || name in active || selection in active ||
                fbActiveLike.matches(name) || fbActiveLike.matches(selection)
        }
        return selected || name in active || selection in active ||
            (app != TrackedApp.REDDIT && (name.startsWith("unlike ") || name.startsWith("undo like ")))
    }

    fun parseInstagramLikeCount(label: String): Long? =
        instagramLikeCount.find(label)?.groupValues?.getOrNull(1)?.replace(",", "")?.toLongOrNull()

    fun actionState(labels: List<String>): String = labels.map(::normalize).firstOrNull {
        it in activeVote || it in activeLike
    } ?: labels.map(::normalize).firstOrNull { it == "upvote" || it == "like" }.orEmpty()

    private fun normalize(value: String) =
        value.lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ")
}
