package gratis.anon.mail

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ComposeFragment : Fragment() {

    private val scope = CoroutineScope(Dispatchers.Main)

    private lateinit var to: EditText
    private lateinit var cc: EditText
    private lateinit var subject: EditText
    private lateinit var body: EditText
    private lateinit var btnSend: Button

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?
    ): View = inflater.inflate(R.layout.fragment_compose, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        to = view.findViewById(R.id.to)
        cc = view.findViewById(R.id.cc)
        subject = view.findViewById(R.id.subject)
        body = view.findViewById(R.id.body)
        btnSend = view.findViewById(R.id.btnSend)

        arguments?.let { a ->
            to.setText(a.getString(ARG_TO, ""))
            subject.setText(a.getString(ARG_SUBJECT, ""))
            body.setText(a.getString(ARG_BODY, ""))
        }

        btnSend.setOnClickListener { onSend() }
        view.findViewById<Button>(R.id.btnEncrypt).setOnClickListener { onEncrypt() }
    }

    private fun onEncrypt() {
        val contacts = (requireActivity() as MainActivity).roster.list()
        if (contacts.isEmpty()) {
            UiUtils.toast(requireContext(), "import a contact's public key on // PGP KEYS first")
            return
        }
        val text = body.text.toString()
        if (text.isEmpty()) {
            UiUtils.toast(requireContext(), "nothing to encrypt")
            return
        }
        // Auto-pick by To: address if a contact matches; otherwise prompt.
        val toAddr = to.text.toString().substringAfter('<', "")
            .substringBefore('>')
            .ifEmpty { to.text.toString().trim() }
            .lowercase()
        val match = contacts.firstOrNull { it.displayName.lowercase().contains(toAddr) && toAddr.isNotEmpty() }
        if (match != null) {
            doEncrypt(match, text)
            return
        }
        val labels = contacts.map { "${it.displayName}\n${it.prettyFingerprint}" }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle("Encrypt to which contact?")
            .setItems(labels) { _, which -> doEncrypt(contacts[which], text) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun doEncrypt(contact: ContactRoster.Contact, plain: String) {
        scope.launch {
            try {
                val armored = withContext(Dispatchers.Default) {
                    PgpHelper.encryptToRecipient(plain.toByteArray(), contact.ring)
                }
                body.setText(String(armored))
                status("> encrypted to ${contact.displayName}")
            } catch (t: Throwable) {
                status("PGP ENCRYPT FAILED: ${t.message}")
            }
        }
    }

    private fun onSend() {
        val toS = to.text.toString().trim()
        if (toS.isEmpty()) return UiUtils.toast(requireContext(), "to: is required")
        val account = (requireActivity() as MainActivity).accountStore.load()
            ?: return UiUtils.toast(requireContext(), "no account")

        status("sending…")
        btnSend.isEnabled = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    MailClient(account).sendMessage(
                        toS,
                        cc.text.toString().trim(),
                        subject.text.toString(),
                        body.text.toString()
                    )
                }
                status("> sent")
                requireActivity().onBackPressedDispatcher.onBackPressed()
            } catch (t: Throwable) {
                status("SEND FAILED: ${t.message}")
            } finally {
                btnSend.isEnabled = true
            }
        }
    }

    private fun status(msg: String) = (requireActivity() as MainActivity).setStatus(msg)

    companion object {
        private const val ARG_TO = "to"
        private const val ARG_SUBJECT = "subj"
        private const val ARG_BODY = "body"
        fun newInstance(to: String, subject: String, body: String): ComposeFragment =
            ComposeFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_TO, to)
                    putString(ARG_SUBJECT, subject)
                    putString(ARG_BODY, body)
                }
            }
    }
}
