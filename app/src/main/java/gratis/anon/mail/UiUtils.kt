package gratis.anon.mail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

object UiUtils {
    fun toast(context: Context, msg: String) {
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    /**
     * In-dialog EditText with explicit black text (matches the v0.3.x fix
     * in Anon PGP — Material3 dialogs come out light on most devices and
     * white text disappears).
     */
    fun dialogEditText(
        context: Context,
        hint: String,
        inputType: Int = InputType.TYPE_CLASS_TEXT
    ): EditText = EditText(context).apply {
        this.inputType = inputType
        this.hint = hint
        setTextColor(Color.BLACK)
        setHintTextColor(Color.DKGRAY)
    }

    /** Prompt for {@code fingerprint}'s passphrase, caching it per-process. */
    fun ensurePassphrase(
        context: Context,
        fingerprint: String,
        force: Boolean = false,
        onResult: (CharArray) -> Unit
    ) {
        if (!force) Session.passphraseFor(fingerprint)?.let { onResult(it); return }

        val pwField = dialogEditText(
            context,
            hint = "key passphrase",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        val dialog = AlertDialog.Builder(context)
            .setTitle("Unlock key")
            .setMessage(fingerprint.chunked(4).joinToString(" "))
            .setView(pwField)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("UNLOCK") { _, _ ->
                val pass = pwField.text.toString().toCharArray()
                Session.setPassphrase(fingerprint, pass)
                onResult(pass)
            }
            .create()
        dialog.window?.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        dialog.show()
    }
}
