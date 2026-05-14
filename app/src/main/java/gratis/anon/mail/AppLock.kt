package gratis.anon.mail

/**
 * Process-wide app lock state. Tracks when the app was last backgrounded so
 * MainActivity can decide whether to gate `onResume` with [LockActivity].
 */
object AppLock {

    /** Grace window after backgrounding during which we DON'T re-lock. */
    const val GRACE_MS: Long = 60_000L

    @Volatile private var locked: Boolean = false
    @Volatile private var backgroundedAt: Long = 0L

    fun isLocked(): Boolean = locked

    fun markUnlocked() {
        locked = false
        backgroundedAt = 0L
    }

    fun markLocked() {
        locked = true
    }

    fun onAppBackgrounded() {
        backgroundedAt = System.currentTimeMillis()
    }

    fun onAppForegrounded(pinConfigured: Boolean): Boolean {
        if (!pinConfigured) {
            locked = false
            return false
        }
        if (locked) return true
        val bg = backgroundedAt
        if (bg > 0L && System.currentTimeMillis() - bg > GRACE_MS) {
            locked = true
        }
        backgroundedAt = 0L
        return locked
    }

    fun lockOnProcessStart() {
        locked = true
    }
}
