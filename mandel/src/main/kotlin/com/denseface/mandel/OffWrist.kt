package com.denseface.mandel

/**
 * Time the watch spends off the wrist or on the charger counts as neither sitting still nor moving
 * (magic-todo n71v, Alex: "when it sits on the charger or isn't on my wrist. This shouldn't count
 * as either moving or sitting still"). While off, steps are ignored and the still time is frozen;
 * when the watch comes back on, the last movement is moved forward by the time it was off, so the
 * still time carries on from where it stopped. Times are epoch ms.
 */
class OffWrist(offSinceMs: Long? = null) {
    /** When the current off spell started, or null while worn. */
    var offSinceMs: Long? = offSinceMs; private set
    private var lastOffStart = Long.MAX_VALUE
    private var lastOffEnd = Long.MIN_VALUE

    val off get() = offSinceMs != null

    /**
     * The watch is now [off] (or worn). Returns the last movement adjusted for an off spell that
     * just ended (shifted by its length, at most to [nowMs]); otherwise [lastMovedMs] unchanged.
     */
    fun set(off: Boolean, nowMs: Long, lastMovedMs: Long?): Long? {
        val since = offSinceMs
        if (off) {
            if (since == null) offSinceMs = nowMs
            return lastMovedMs
        }
        if (since == null) return lastMovedMs
        offSinceMs = null
        lastOffStart = since; lastOffEnd = nowMs
        return lastMovedMs?.let { minOf(nowMs, it + (nowMs - since)) }
    }

    /** Was the watch off at [atMs] (the current spell or the last finished one)? */
    fun offAt(atMs: Long): Boolean {
        val since = offSinceMs
        return (since != null && atMs >= since) || atMs in lastOffStart..lastOffEnd
    }

    /** The still time shown while off: frozen at what it was when the watch came off. */
    fun frozenStillMs(lastMovedMs: Long): Long? = offSinceMs?.let { maxOf(0L, it - lastMovedMs) }

    companion object {
        /** "5m" / "1h 5m", like the face's live SHORT_DUAL_UNIT count. */
        fun format(ms: Long): String {
            val m = ms / 60_000
            return if (m < 60) "${m}m" else if (m % 60 == 0L) "${m / 60}h" else "${m / 60}h ${m % 60}m"
        }
    }
}
