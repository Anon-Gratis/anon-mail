package gratis.anon.mail

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.fragment.app.Fragment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MessageViewFragment : Fragment() {

    private val scope = CoroutineScope(Dispatchers.Main)
    private lateinit var folder: String
    private var uid: Long = -1L
    private var loaded: MailClient.MessageBody? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        folder = arguments?.getString(ARG_FOLDER) ?: "INBOX"
        uid = arguments?.getLong(ARG_UID) ?: -1L
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?
    ): View = inflater.inflate(R.layout.fragment_message_view, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val headerLines = view.findViewById<TextView>(R.id.headerLines)
        val body = view.findViewById<TextView>(R.id.body)
        val btnDecrypt = view.findViewById<Button>(R.id.btnDecrypt)

        btnDecrypt.setOnClickListener {
            val m = loaded ?: return@setOnClickListener
            val block = extractPgpBlock(m.plain) ?: return@setOnClickListener
            val ring = Session.activeRing ?: run {
                UiUtils.toast(requireContext(), "no active PGP key — import one on // PGP KEYS")
                return@setOnClickListener
            }
            val fp = PgpHelper.fingerprintCompact(ring.publicKey)
            UiUtils.ensurePassphrase(requireContext(), fp) { pass ->
                status("decrypting…")
                scope.launch {
                    try {
                        val plain = withContext(Dispatchers.Default) {
                            PgpHelper.decryptFromArmored(block.toByteArray(), ring, pass)
                        }
                        body.text = String(plain)
                        status("> decrypted with ${PgpHelper.firstUserId(ring.publicKey) ?: ""}")
                    } catch (t: Throwable) {
                        status("DECRYPT FAILED: ${t.message}")
                        Session.clearPassphrase(fp)
                    }
                }
            }
        }

        view.findViewById<Button>(R.id.btnReply).setOnClickListener {
            val m = loaded ?: return@setOnClickListener
            val replyTo = m.header.from
            val replySubject = if (m.header.subject.startsWith("Re:", ignoreCase = true))
                m.header.subject else "Re: ${m.header.subject}"
            val quoted = m.plain.lineSequence().joinToString("\n") { "> $it" }
            (requireActivity() as MainActivity).pushFragment(
                ComposeFragment.newInstance(replyTo, replySubject, "\n\n--- ${m.header.from} wrote ---\n$quoted")
            )
        }
        view.findViewById<Button>(R.id.btnCopy).setOnClickListener {
            val m = loaded ?: return@setOnClickListener
            UiUtils.copyToClipboard(requireContext(), "mail body", m.plain)
            UiUtils.toast(requireContext(), "body copied")
        }

        val account = (requireActivity() as MainActivity).accountStore.load()
            ?: return run { status("ERROR: account missing") }
        status("loading message…")
        scope.launch {
            try {
                val msg = withContext(Dispatchers.IO) {
                    MailClient(account).getMessage(folder, uid)
                }
                if (msg == null) {
                    status("ERROR: message not found")
                    return@launch
                }
                loaded = msg
                headerLines.text =
                    "From: ${msg.header.from}\nTo:   ${msg.to}\nDate: ${msg.header.date}\nSubj: ${msg.header.subject}"
                body.text = msg.plain.ifBlank { msg.html?.let { stripHtml(it) } ?: "(empty message)" }
                btnDecrypt.visibility =
                    if (extractPgpBlock(msg.plain) != null) View.VISIBLE else View.GONE
                status("> message loaded")
            } catch (t: Throwable) {
                status("ERROR: ${t.message}")
            }
        }
    }

    /** Find an inline PGP message block in {@code text}, returning the armored body or null. */
    private fun extractPgpBlock(text: String): String? {
        val begin = text.indexOf("-----BEGIN PGP MESSAGE-----")
        if (begin < 0) return null
        val end = text.indexOf("-----END PGP MESSAGE-----", begin)
        if (end < 0) return null
        return text.substring(begin, end + "-----END PGP MESSAGE-----".length)
    }

    /** Crude HTML→plaintext: drop tags, decode common entities. v0.2 may add WebView with JS off. */
    private fun stripHtml(html: String): String =
        html.replace(Regex("<br\\s*/?\\s*>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</p>", RegexOption.IGNORE_CASE), "\n\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()

    private fun status(msg: String) = (requireActivity() as MainActivity).setStatus(msg)

    companion object {
        private const val ARG_FOLDER = "folder"
        private const val ARG_UID = "uid"
        fun newInstance(folder: String, uid: Long): MessageViewFragment = MessageViewFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_FOLDER, folder)
                putLong(ARG_UID, uid)
            }
        }
    }
}
