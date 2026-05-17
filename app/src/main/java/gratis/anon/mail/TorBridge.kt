package gratis.anon.mail

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Owns the embedded Tor lifecycle and surfaces its bootstrap state. The
 * underlying library is Guardian Project's tor-android (same one used by Anon
 * XMPP); it broadcasts the same org.torproject.android.intent.action.STATUS
 * actions Orbot does, so apps can treat embedded Tor and Orbot uniformly.
 *
 * Implementation choices:
 *
 *   - bindService rather than startForegroundService. The 5-second
 *     startForeground deadline on Android 14+ is uncatchable from try/catch
 *     and crashes the app silently ~5-7s after launch if the bootstrap is
 *     slow. Binding works because the AAR's manifest declares the service
 *     and we just need the JVM to keep it alive.
 *
 *   - The bind is deferred by 2s after onCreate to avoid racing with the
 *     activity's own startup work.
 *
 *   - Status is stored in a static volatile field so a freshly-attached
 *     listener picks up the current value instead of waiting for the next
 *     broadcast.
 */
object TorBridge {

    const val ACTION_STATUS = "org.torproject.android.intent.action.STATUS"
    const val EXTRA_STATUS = "org.torproject.android.intent.extra.STATUS"

    const val STATUS_ON = "ON"
    const val STATUS_OFF = "OFF"
    const val STATUS_STARTING = "STARTING"
    const val STATUS_STOPPING = "STOPPING"

    /**
     * SOCKS5 port the embedded Tor binds to on 127.0.0.1.
     *
     * Per-app port to avoid collisions when multiple Anon-Tor apps run on the
     * same device — they all embed info.guardianproject:tor-android which
     * defaults to 9050, so whichever app launches first wins the port and the
     * rest fail silently with EADDRINUSE (tor binary exits, never broadcasts
     * STATUS_ON, the host app blocks forever waiting on a circuit).
     *
     * Assignments (keep in sync with the other Anon-Tor apps):
     *   Anon XMPP        → 9050   (legacy default, unchanged)
     *   Anon Mail        → 9150   (this app)
     *   Anon Mumble      → 9250
     *   Anon WhistleBlower → 9450
     *   Anon Social      → 9550
     */
    const val SOCKS_PORT = 9150
    const val SOCKS_HOST = "127.0.0.1"

    @Volatile var status: String = "UNKNOWN"
        private set

    val isReady: Boolean get() = status == STATUS_ON

    private var connection: ServiceConnection? = null
    private var globalReceiver: BroadcastReceiver? = null
    private val listeners = mutableListOf<(String) -> Unit>()

    fun start(context: Context) {
        if (connection != null) return  // already started
        // Pre-write the user torrc with our per-app SOCKSPort BEFORE bindService.
        // tor-android's setDefaultProxyPorts() hardcodes "SOCKSPort 9050" (or
        // "auto" when 9050 is taken) into torrc-defaults and does NOT honor
        // TorService.socksPort — that field is a read-back populated by
        // getSocksPort(), not a config knob. Tor parses torrc AFTER
        // torrc-defaults and SOCKSPort directives are additive, so writing
        // "SOCKSPort 9150" to torrc opens our per-app port alongside whatever
        // the defaults gave us. (Diagnosed 2026-05-17 on Anon Social.)
        writeUserTorrc(context.applicationContext)
        // Set the static field too so anything that calls getSocksPort()
        // reads back our port rather than 0.
        org.torproject.jni.TorService.socksPort = SOCKS_PORT
        installStatusReceiver(context.applicationContext)
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                val conn = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                        Log.d(AnonMailApp.TAG, "embedded Tor bound: $name (SOCKS $SOCKS_PORT)")
                    }
                    override fun onServiceDisconnected(name: ComponentName?) {
                        Log.w(AnonMailApp.TAG, "embedded Tor disconnected: $name")
                    }
                }
                connection = conn
                val intent = Intent(context, org.torproject.jni.TorService::class.java)
                val ok = context.applicationContext.bindService(
                    intent, conn, Context.BIND_AUTO_CREATE
                )
                Log.d(AnonMailApp.TAG, "embedded Tor bindService -> $ok (SOCKS $SOCKS_PORT)")
            } catch (t: Throwable) {
                Log.e(AnonMailApp.TAG, "could not bind embedded Tor", t)
            }
        }, 2000L)
    }

    private fun writeUserTorrc(ctx: Context) {
        try {
            val torrc = org.torproject.jni.TorService.getTorrc(ctx)
            torrc.parentFile?.mkdirs()
            torrc.writeText("SOCKSPort $SOCKS_PORT\n")
            Log.d(AnonMailApp.TAG, "wrote user torrc → $torrc with SOCKSPort $SOCKS_PORT")
        } catch (t: Throwable) {
            Log.e(AnonMailApp.TAG, "failed to write user torrc", t)
        }
    }

    private fun installStatusReceiver(ctx: Context) {
        if (globalReceiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val s = intent?.getStringExtra(EXTRA_STATUS) ?: return
                status = s
                synchronized(listeners) { listeners.forEach { it(s) } }
            }
        }
        globalReceiver = r
        ContextCompat.registerReceiver(
            ctx, r, IntentFilter(ACTION_STATUS), ContextCompat.RECEIVER_EXPORTED
        )
    }

    /** Subscribe; receives the current status immediately and on every change. */
    fun observe(listener: (String) -> Unit): () -> Unit {
        synchronized(listeners) { listeners.add(listener) }
        listener(status)
        return {
            synchronized(listeners) { listeners.remove(listener) }
        }
    }
}
