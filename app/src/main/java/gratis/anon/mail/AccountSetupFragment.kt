package gratis.anon.mail

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import androidx.fragment.app.Fragment
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Tabbed sign-in: tab 0 is the platform-specific @anon.gratis flow (username +
 * password + display name; all server config locked); tab 1 is manual IMAP /
 * SMTP for other providers / power users. Both tabs save to the same
 * AccountStore.Account; the active tab determines which validation + factory
 * path runs on submit.
 */
class AccountSetupFragment : Fragment() {

    private val scope = CoroutineScope(Dispatchers.Main)

    private lateinit var tabs: TabLayout
    private lateinit var panelAnon: View
    private lateinit var panelManual: View

    // Tab 0 — anon.gratis
    private lateinit var anonUsername: EditText
    private lateinit var anonPassword: EditText
    private lateinit var anonDisplayName: EditText
    private lateinit var btnSaveAnon: Button

    // Tab 1 — manual
    private lateinit var email: EditText
    private lateinit var password: EditText
    private lateinit var displayName: EditText
    private lateinit var imapHost: EditText
    private lateinit var imapPort: EditText
    private lateinit var imapStartTls: CheckBox
    private lateinit var smtpHost: EditText
    private lateinit var smtpPort: EditText
    private lateinit var smtpStartTls: CheckBox
    private lateinit var btnSaveManual: Button

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?
    ): View = inflater.inflate(R.layout.fragment_account_setup, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        tabs = view.findViewById(R.id.tabs)
        panelAnon = view.findViewById(R.id.panelAnon)
        panelManual = view.findViewById(R.id.panelManual)

        anonUsername = view.findViewById(R.id.anonUsername)
        anonPassword = view.findViewById(R.id.anonPassword)
        anonDisplayName = view.findViewById(R.id.anonDisplayName)
        btnSaveAnon = view.findViewById(R.id.btnSaveAnon)

        email = view.findViewById(R.id.email)
        password = view.findViewById(R.id.password)
        displayName = view.findViewById(R.id.displayName)
        imapHost = view.findViewById(R.id.imapHost)
        imapPort = view.findViewById(R.id.imapPort)
        imapStartTls = view.findViewById(R.id.imapStartTls)
        smtpHost = view.findViewById(R.id.smtpHost)
        smtpPort = view.findViewById(R.id.smtpPort)
        smtpStartTls = view.findViewById(R.id.smtpStartTls)
        btnSaveManual = view.findViewById(R.id.btnSaveManual)

        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = selectTab(tab.position)
            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })

        store().load()?.let { a ->
            if (a.email.endsWith("@${AccountStore.ANON_DOMAIN}")) {
                anonUsername.setText(a.email.substringBefore('@'))
                anonPassword.setText(a.password)
                anonDisplayName.setText(a.displayName)
                tabs.getTabAt(0)?.select()
            } else {
                email.setText(a.email)
                password.setText(a.password)
                displayName.setText(a.displayName)
                imapHost.setText(a.imapHost)
                imapPort.setText(a.imapPort.toString())
                imapStartTls.isChecked = a.imapUseStartTls
                smtpHost.setText(a.smtpHost)
                smtpPort.setText(a.smtpPort.toString())
                smtpStartTls.isChecked = a.smtpUseStartTls
                tabs.getTabAt(1)?.select()
            }
        }

        // Auto-fill IMAP / SMTP host fields on email blur in the manual panel.
        email.setOnFocusChangeListener { _, has -> if (!has) autofillHostsFromEmail() }

        btnSaveAnon.setOnClickListener { onSaveAnon() }
        btnSaveManual.setOnClickListener { onSaveManual() }
    }

    private fun selectTab(position: Int) {
        when (position) {
            0 -> {
                panelAnon.visibility = View.VISIBLE
                panelManual.visibility = View.GONE
            }
            1 -> {
                panelAnon.visibility = View.GONE
                panelManual.visibility = View.VISIBLE
            }
        }
    }

    private fun autofillHostsFromEmail() {
        val addr = email.text.toString().trim()
        if (addr.isEmpty() || !addr.contains('@')) return
        val defaults = AccountStore.defaultsFor(addr)
        if (imapHost.text.isNullOrEmpty()) imapHost.setText(defaults.imapHost)
        if (smtpHost.text.isNullOrEmpty()) smtpHost.setText(defaults.smtpHost)
        if (imapPort.text.isNullOrEmpty()) imapPort.setText(defaults.imapPort.toString())
        if (smtpPort.text.isNullOrEmpty()) smtpPort.setText(defaults.smtpPort.toString())
        if (displayName.text.isNullOrEmpty()) displayName.setText(defaults.displayName)
    }

    private fun onSaveAnon() {
        val u = anonUsername.text.toString().trim().lowercase()
        val pw = anonPassword.text.toString()
        val dn = anonDisplayName.text.toString().trim()
        if (!LOCALPART_RE.matches(u)) {
            UiUtils.toast(requireContext(),
                "username must be 1-64 chars: a-z, 0-9, dot, dash, underscore")
            return
        }
        if (pw.isEmpty()) {
            UiUtils.toast(requireContext(), "password required")
            return
        }
        val account = AccountStore.forAnonGratis(
            localpart = u,
            password = pw,
            displayName = dn.ifEmpty { u }
        )
        verifyAnonAndChallenge(account)
    }

    /** anon.gratis path: verify IMAP password, then trigger the server's PGP
     *  2FA challenge before letting the account land in storage. */
    private fun verifyAnonAndChallenge(account: AccountStore.Account) {
        btnSaveAnon.isEnabled = false
        status("verifying ${account.email}…")
        scope.launch {
            // Step 1: IMAP password check
            val (imapOk, imapErr) = withContext(Dispatchers.IO) {
                runCatching { MailClient(account).listFolders() }.fold(
                    onSuccess = { true to null },
                    onFailure = { false to (it.message ?: it::class.java.simpleName) }
                )
            }
            if (!imapOk) {
                status("CONNECT FAILED: $imapErr")
                btnSaveAnon.isEnabled = true
                return@launch
            }
            // Step 2: ask the webmail to mint a PGP challenge for this user.
            status("requesting PGP 2FA challenge…")
            val r = withContext(Dispatchers.IO) {
                PgpApi.start(account.email, account.password)
            }
            when (r) {
                is PgpApi.StartResult.Ok -> {
                    status("> awaiting PGP nonce")
                    (requireActivity() as MainActivity).pushFragment(
                        PgpChallengeFragment.newInstance(
                            account, r.challenge.id, r.challenge.encrypted
                        )
                    )
                    // Re-enable in case the user backs out of the challenge.
                    btnSaveAnon.isEnabled = true
                }
                is PgpApi.StartResult.NoPubkeyEnrolled -> {
                    status("PGP 2FA not enrolled — see webmail to set up")
                    UiUtils.toast(requireContext(),
                        getString(R.string.twofa_not_enrolled))
                    btnSaveAnon.isEnabled = true
                }
                is PgpApi.StartResult.InvalidCredentials -> {
                    status("CONNECT FAILED: server rejected credentials")
                    btnSaveAnon.isEnabled = true
                }
                is PgpApi.StartResult.Err -> {
                    status("2FA HANDSHAKE FAILED: ${r.message}")
                    btnSaveAnon.isEnabled = true
                }
            }
        }
    }

    private fun onSaveManual() {
        autofillHostsFromEmail()
        val account = AccountStore.Account(
            email = email.text.toString().trim(),
            displayName = displayName.text.toString().trim(),
            password = password.text.toString(),
            imapHost = imapHost.text.toString().trim(),
            imapPort = imapPort.text.toString().trim().toIntOrNull() ?: 993,
            imapUseStartTls = imapStartTls.isChecked,
            smtpHost = smtpHost.text.toString().trim(),
            smtpPort = smtpPort.text.toString().trim().toIntOrNull() ?: 465,
            smtpUseStartTls = smtpStartTls.isChecked
        )
        if (account.email.isBlank() || account.password.isEmpty()) {
            UiUtils.toast(requireContext(), "email and password are required")
            return
        }
        if (account.imapHost.isBlank() || account.smtpHost.isBlank()) {
            UiUtils.toast(requireContext(), "fill in IMAP and SMTP hosts")
            return
        }
        verifyAndSave(account, btnSaveManual)
    }

    private fun verifyAndSave(account: AccountStore.Account, btn: Button) {
        btn.isEnabled = false
        status("verifying ${account.email}…")
        scope.launch {
            val (ok, err) = withContext(Dispatchers.IO) {
                runCatching { MailClient(account).listFolders() }.fold(
                    onSuccess = { true to null },
                    onFailure = { false to (it.message ?: it::class.java.simpleName) }
                )
            }
            if (!ok) {
                status("CONNECT FAILED: $err")
                btn.isEnabled = true
                return@launch
            }
            val isAddingToExisting = store().hasAccount()
            store().save(account)   // upserts + sets active
            status("> signed in to ${account.email}")
            val main = requireActivity() as MainActivity
            if (isAddingToExisting) {
                // Reached via "+ ADD ACCOUNT" in the switcher — pop back to
                // the folder list (which is below us on the back stack).
                main.supportFragmentManager.popBackStack()
            } else {
                // First-ever account — install the folder list as the root.
                main.replaceFragment(FolderListFragment())
            }
        }
    }

    private fun store() = (requireActivity() as MainActivity).accountStore
    private fun status(msg: String) = (requireActivity() as MainActivity).setStatus(msg)

    companion object {
        private val LOCALPART_RE = Regex("^[a-z0-9._-]{1,64}$")
    }
}
