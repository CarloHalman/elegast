package nl.elegast.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue

/** What the tag step hands to the core: the typed words and the tags that were ticked. */
data class TagStepResult(val typed: String, val pickedTagIds: List<String>) {
    /** True when the user entered nothing. */
    val isEmpty get() = typed.isBlank() && pickedTagIds.isEmpty()
}

/**
 * The state of one tag step. The step closes by itself when it was not touched for [autoCloseMs]. The first touch,
 * typing, ticking or speaking stops the countdown for good, and the step then waits for OK. Whatever was typed or ticked is kept when it closes, and [take] gives it out only once.
 */
class TagStepSession(startMs: Long, private val autoCloseMs: Long = AUTO_CLOSE_MS) {
    var typed by mutableStateOf("")
        private set
    val picked = mutableStateListOf<String>()
    private var lastTouchMs = startMs
    private var taken = false

    /** True once anything was touched, ticked, typed or spoken: the countdown has stopped for good and the step waits for OK. */
    var interacted by mutableStateOf(false)
        private set

    /** The session as plain values that survive a rotation and the app being stopped in the background. */
    fun toSaved(): List<Any> = listOf(typed, ArrayList(picked), lastTouchMs, taken, interacted)

    fun touch(nowMs: Long) {
        lastTouchMs = nowMs
        interacted = true
    }

    fun type(text: String, nowMs: Long) {
        typed = text
        touch(nowMs)
    }

    /** Adds spoken words after what is typed. */
    fun addWords(words: List<String>, nowMs: Long) {
        typed = (typed.trimEnd() + " " + words.joinToString(" ")).trim()
        touch(nowMs)
    }

    fun toggle(tagId: String, nowMs: Long) {
        if (!picked.remove(tagId)) picked.add(tagId)
        touch(nowMs)
    }

    fun remainingMs(nowMs: Long): Long =
        if (interacted) autoCloseMs else (autoCloseMs - (nowMs - lastTouchMs)).coerceIn(0, autoCloseMs)

    fun isExpired(nowMs: Long): Boolean = !interacted && remainingMs(nowMs) == 0L

    /** Whole seconds left, rounded up, for the countdown. */
    fun secondsLeft(nowMs: Long): Int = ((remainingMs(nowMs) + 999) / 1000).toInt()

    /** The entry to save. The first call gives it, later calls give null, so it is saved once. */
    fun take(): TagStepResult? {
        if (taken) return null
        taken = true
        return TagStepResult(typed, picked.toList())
    }

    companion object {
        const val AUTO_CLOSE_MS = 5000L

        /** Gives back a session from [toSaved]. */
        fun fromSaved(saved: List<Any?>, autoCloseMs: Long = AUTO_CLOSE_MS): TagStepSession =
            TagStepSession(saved[2] as Long, autoCloseMs).apply {
                typed = saved[0] as String
                picked.addAll((saved[1] as List<*>).filterIsInstance<String>())
                taken = saved[3] as Boolean
                interacted = saved[4] as Boolean
            }

        val Saver = listSaver<TagStepSession, Any>(save = { it.toSaved() }, restore = { fromSaved(it) })
    }
}
