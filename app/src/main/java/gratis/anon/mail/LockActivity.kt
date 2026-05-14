package gratis.anon.mail

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * Full-screen unlock gate shown whenever [AppLock.isLocked] is true and a PIN
 * is configured. Returns to [MainActivity] on success; back button minimizes
 * the app rather than bypassing the lock.
 */
class LockActivity : AppCompatActivity() {

    private lateinit var pinField: EditText
    private lateinit var unlockBtn: Button
    private lateinit var biometricBtn: Button
    private lateinit var errorText: TextView
    private lateinit var pinStore: PinStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContentView(R.layout.activity_lock)

        pinStore = PinStore(applicationContext)

        pinField = findViewById(R.id.pinField)
        unlockBtn = findViewById(R.id.unlockBtn)
        biometricBtn = findViewById(R.id.biometricBtn)
        errorText = findViewById(R.id.errorText)

        unlockBtn.setOnClickListener { attemptPinUnlock() }
        pinField.setOnEditorActionListener { _, _, _ -> attemptPinUnlock(); true }

        if (pinStore.isBiometricEnabled() && BiometricHelper.isAvailable(applicationContext)) {
            biometricBtn.visibility = android.view.View.VISIBLE
            biometricBtn.setOnClickListener { promptBiometric() }
            biometricBtn.post { promptBiometric() }
        }
    }

    override fun onBackPressed() {
        moveTaskToBack(true)
    }

    private fun attemptPinUnlock() {
        val pin = pinField.text.toString().toCharArray()
        if (pin.isEmpty()) return
        val ok = pinStore.verifyPin(pin)
        pin.fill('0')
        pinField.text.clear()
        if (ok) {
            unlock()
        } else {
            errorText.text = "incorrect PIN"
            errorText.visibility = android.view.View.VISIBLE
        }
    }

    private fun promptBiometric() {
        BiometricHelper.prompt(
            this,
            title = "Unlock Anon Mail",
            subtitle = "Use your biometric to unlock",
            onSuccess = { unlock() },
            onFail = { _, _ -> /* user can still type PIN */ },
        )
    }

    private fun unlock() {
        AppLock.markUnlocked()
        // Just finish — MainActivity (already in the back stack with content
        // inflated) resumes underneath. Its onResume's gateOnLock sees
        // AppLock.isLocked()==false and proceeds normally.
        finish()
    }
}
