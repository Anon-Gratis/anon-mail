package gratis.anon.mail

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Guardian Project Panic API receiver. On TRIGGER, wipes every byte of
 * app-private data (account config, cached messages) via
 * ActivityManager.clearApplicationUserData(), then exits.
 *
 * Pair with Ripple from F-Droid to bind a trigger.
 */
class PanicReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_TRIGGER) return
        Log.w(AnonMailApp.TAG, "PANIC TRIGGER — wiping all data and exiting")
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am?.clearApplicationUserData() == true) return
        } catch (t: Throwable) {
            Log.e(AnonMailApp.TAG, "panic wipe failed; exiting anyway", t)
        }
        kotlin.system.exitProcess(0)
    }

    companion object {
        const val ACTION_TRIGGER = "info.guardianproject.panic.action.TRIGGER"
    }
}
