package gratis.anon.mail

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment

class MainActivity : AppCompatActivity() {

    lateinit var statusLine: TextView
        private set

    private lateinit var torBadge: TextView
    private var torUnsubscribe: (() -> Unit)? = null

    lateinit var accountStore: AccountStore
        private set

    lateinit var vault: KeyVault
        private set
    lateinit var roster: ContactRoster
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No gateOnLock() in onCreate — onResume handles it. Calling here AND
        // in onResume on cold start fired two LockActivity instances back-to-back
        // (onCreate → onStart → onResume runs synchronously, and AppLock.isLocked()
        // is still true at both points). User had to enter the PIN twice.
        // (Mail 0.8.4 bug.)
        setContentView(R.layout.activity_main)
        statusLine = findViewById(R.id.statusLine)
        torBadge = findViewById(R.id.torBadge)
        torUnsubscribe = TorBridge.observe { s -> runOnUiThread { renderTorBadge(s) } }

        accountStore = AccountStore(this)
        vault = KeyVault(this)
        roster = ContactRoster(this)
        if (Session.activeRing == null) Session.activeRing = vault.getActive()?.ring

        if (savedInstanceState == null) {
            val first: Fragment =
                if (accountStore.hasAccount()) FolderListFragment()
                else AccountSetupFragment()
            supportFragmentManager.beginTransaction()
                .replace(R.id.container, first)
                .commitNow()
        }
    }

    override fun onResume() {
        super.onResume()
        gateOnLock()
    }

    private fun gateOnLock() {
        if (PinStore(applicationContext).hasPin() && AppLock.isLocked()) {
            startActivity(Intent(this, LockActivity::class.java))
        }
    }

    fun pushFragment(f: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.container, f)
            .addToBackStack(null)
            .commit()
    }

    fun replaceFragment(f: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.container, f)
            .commit()
    }

    fun setStatus(msg: String) {
        statusLine.text = if (msg.startsWith(">") || msg.startsWith("ERROR")) msg else "> $msg"
    }

    override fun onDestroy() {
        torUnsubscribe?.invoke()
        torUnsubscribe = null
        super.onDestroy()
    }

    private fun renderTorBadge(status: String) {
        when (status) {
            TorBridge.STATUS_ON -> {
                torBadge.text = "[TOR: ON]"
                torBadge.setTextColor(Color.WHITE)
            }
            TorBridge.STATUS_OFF -> {
                torBadge.text = "[TOR: OFF]"
                torBadge.setTextColor(Color.parseColor("#FFFF0000"))
            }
            TorBridge.STATUS_STARTING -> {
                torBadge.text = "[TOR: STARTING]"
                torBadge.setTextColor(Color.parseColor("#FFCCCCCC"))
            }
            TorBridge.STATUS_STOPPING -> {
                torBadge.text = "[TOR: STOPPING]"
                torBadge.setTextColor(Color.parseColor("#FF888888"))
            }
            else -> {
                torBadge.text = "[TOR: $status]"
                torBadge.setTextColor(Color.parseColor("#FF888888"))
            }
        }
    }
}
