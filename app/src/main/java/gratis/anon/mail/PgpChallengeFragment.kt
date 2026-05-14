package gratis.anon.mail

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.fragment.app.Fragment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Mid-sign-in screen for @anon.gratis accounts. Server has already accepted
 * the IMAP password and minted a PGP challenge; we show the encrypted block,
 * the user decrypts it locally (Anon PGP / gpg / OpenKeychain / etc), pastes
 * the 32-char base32 nonce, and only after the server verifies it do we save
 * the account.
 */
class PgpChallengeFragment : Fragment() {

    private val scope = CoroutineScope(Dispatchers.Main)
    private lateinit var pending: AccountStore.Account
    private lateinit var challengeId: String
    private lateinit var encrypted: String

    private lateinit var ciphertextView: TextView
    private lateinit var nonceInput: EditText
    private lateinit var btnVerify: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val a = requireArguments()
        pending = AccountStore.Account(
            email           = a.getString(ARG_EMAIL, ""),
            displayName     = a.getString(ARG_DISPLAY, ""),
            password        = a.getString(ARG_PASSWORD, ""),
            imapHost        = a.getString(ARG_IMAP_HOST, ""),
            imapPort        = a.getInt(ARG_IMAP_PORT, 993),
            imapUseStartTls = a.getBoolean(ARG_IMAP_STARTTLS, false),
            smtpHost        = a.getString(ARG_SMTP_HOST, ""),
            smtpPort        = a.getInt(ARG_SMTP_PORT, 587),
            smtpUseStartTls = a.getBoolean(ARG_SMTP_STARTTLS, true)
        )
        challengeId = a.getString(ARG_CHALLENGE_ID, "")
        encrypted   = a.getString(ARG_ENCRYPTED, "")
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?
    ): View = inflater.inflate(R.layout.fragment_pgp_challenge, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        ciphertextView = view.findViewById(R.id.ciphertext)
        nonceInput     = view.findViewById(R.id.nonce)
        btnVerify      = view.findViewById(R.id.btnVerify)

        view.findViewById<TextView>(R.id.accountLine).text = pending.email
        ciphertextView.text = encrypted

        btnVerify.setOnClickListener { onVerify() }
    }

    private fun onVerify() {
        val n = nonceInput.text.toString().trim().uppercase()
        if (!NONCE_RE.matches(n)) {
            UiUtils.toast(requireContext(), "nonce must be 32 chars of A-Z, 2-7")
            return
        }
        btnVerify.isEnabled = false
        status("verifying 2FA nonce…")
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                PgpApi.verify(pending.email, pending.password, challengeId, n)
            }
            when (r) {
                is PgpApi.VerifyResult.Ok -> {
                    val hadAnyBefore = store().hasAccount()
                    store().save(pending)
                    status("> 2FA OK · signed in to ${pending.email}")
                    val main = requireActivity() as MainActivity
                    if (hadAnyBefore) {
                        // Pop two frames: this challenge fragment + the setup
                        // fragment that pushed it.
                        main.supportFragmentManager.popBackStack()
                        main.supportFragmentManager.popBackStack()
                    } else {
                        main.replaceFragment(FolderListFragment())
                    }
                }
                is PgpApi.VerifyResult.Err -> {
                    status("2FA FAILED: ${r.message}")
                    btnVerify.isEnabled = true
                }
            }
        }
    }

    private fun store() = (requireActivity() as MainActivity).accountStore
    private fun status(m: String) = (requireActivity() as MainActivity).setStatus(m)

    companion object {
        private val NONCE_RE = Regex("^[A-Z2-7]{32}$")

        private const val ARG_EMAIL          = "email"
        private const val ARG_DISPLAY        = "display"
        private const val ARG_PASSWORD       = "password"
        private const val ARG_IMAP_HOST      = "imapHost"
        private const val ARG_IMAP_PORT      = "imapPort"
        private const val ARG_IMAP_STARTTLS  = "imapStartTls"
        private const val ARG_SMTP_HOST      = "smtpHost"
        private const val ARG_SMTP_PORT      = "smtpPort"
        private const val ARG_SMTP_STARTTLS  = "smtpStartTls"
        private const val ARG_CHALLENGE_ID   = "challengeId"
        private const val ARG_ENCRYPTED      = "encrypted"

        fun newInstance(
            account: AccountStore.Account, challengeId: String, encrypted: String
        ) = PgpChallengeFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_EMAIL,         account.email)
                putString(ARG_DISPLAY,       account.displayName)
                putString(ARG_PASSWORD,      account.password)
                putString(ARG_IMAP_HOST,     account.imapHost)
                putInt   (ARG_IMAP_PORT,     account.imapPort)
                putBoolean(ARG_IMAP_STARTTLS, account.imapUseStartTls)
                putString(ARG_SMTP_HOST,     account.smtpHost)
                putInt   (ARG_SMTP_PORT,     account.smtpPort)
                putBoolean(ARG_SMTP_STARTTLS, account.smtpUseStartTls)
                putString(ARG_CHALLENGE_ID,  challengeId)
                putString(ARG_ENCRYPTED,     encrypted)
            }
        }
    }
}
