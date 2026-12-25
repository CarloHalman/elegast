package nl.elegast.app

/** Lets through one tap per [windowMs], so the second tap of a double tap does nothing. */
class TapGuard(private val windowMs: Long = WINDOW_MS) {
    private var lastMs: Long? = null

    /** True when this tap may act. */
    fun accept(nowMs: Long): Boolean {
        val last = lastMs
        if (last != null && nowMs - last < windowMs) return false
        lastMs = nowMs
        return true
    }

    companion object {
        const val WINDOW_MS = 600L
    }
}
