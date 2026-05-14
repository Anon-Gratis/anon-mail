package gratis.anon.mail

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.security.Security
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AnonMailApp : Application() {

    override fun onCreate() {
        super.onCreate()
        installCrashLogger()
        // Bouncy Castle for OpenPGP. Insert at index 1 so it wins over the
        // platform-provided "BC" stub that Android ships with.
        Security.removeProvider("BC")
        Security.insertProviderAt(
            org.bouncycastle.jce.provider.BouncyCastleProvider(), 1
        )
        TorBridge.start(this)
        installAppLockHooks()
        installFlagSecure()
    }

    private fun installAppLockHooks() {
        if (PinStore(this).hasPin()) {
            AppLock.lockOnProcessStart()
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                AppLock.onAppBackgrounded()
            }
            override fun onStart(owner: LifecycleOwner) {
                AppLock.onAppForegrounded(PinStore(this@AnonMailApp).hasPin())
            }
        })
    }

    private fun installFlagSecure() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                activity.window.setFlags(
                    WindowManager.LayoutParams.FLAG_SECURE,
                    WindowManager.LayoutParams.FLAG_SECURE,
                )
            }
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    /**
     * Catches uncaught exceptions and writes them to a local log file under
     * the app's external-files dir so the user (or you) can pull them off
     * the device without ever sending anything to a third party.
     *
     * Path: /sdcard/Android/data/gratis.anon.mail/files/anon-crash.log
     */
    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val dir = getExternalFilesDir(null) ?: filesDir
                val f = File(dir, "anon-crash.log")
                val sw = StringWriter()
                val pw = PrintWriter(sw)
                val time = SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss", Locale.US
                ).format(Date())
                pw.println("---")
                pw.println("ts=$time  thread=${thread.name}  device=${Build.MODEL} (${Build.VERSION.SDK_INT})")
                throwable.printStackTrace(pw)
                pw.flush()
                f.appendText(sw.toString())
            } catch (t: Throwable) {
                Log.e(TAG, "crash-logger failed: ${t.message}", t)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        const val TAG = "AnonMail"
    }
}
