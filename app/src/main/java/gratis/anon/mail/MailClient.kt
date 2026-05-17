package gratis.anon.mail

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties
import javax.mail.Address
import javax.mail.Authenticator
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.PasswordAuthentication
import javax.mail.Session
import javax.mail.Transport
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart

/**
 * Stateless-ish wrapper around Jakarta Mail. Each operation opens its own
 * IMAP/SMTP session — simpler than reusing connections and good enough for
 * v0.1 where we just want to fetch and send.
 *
 * Strict TLS verification is enforced via the platform's default
 * SSLSocketFactory + the standard `mail.imap.ssl.checkserveridentity` flag.
 */
class MailClient(private val account: AccountStore.Account) {

    data class FolderInfo(val name: String, val unread: Int, val total: Int)

    data class MessageHeader(
        val uid: Long,
        val folder: String,
        val from: String,
        val subject: String,
        val date: String,
        val unread: Boolean
    )

    data class MessageBody(
        val header: MessageHeader,
        val to: String,
        val cc: String,
        val plain: String,
        val html: String?
    )

    // ─── IMAP ────────────────────────────────────────────────────────────

    fun listFolders(): List<FolderInfo> = withImap { store ->
        store.defaultFolder.list("*")
            .filter { it.type and Folder.HOLDS_MESSAGES != 0 }
            .map { f ->
                val info = try {
                    // Deliberately don't .open() — opening triggers IMAP SELECT
                    // + SEARCH UNSEEN per folder, which over Tor is ~2 RTTs each
                    // and dominates the load time for ~6 folders. With the
                    // folder kept closed, Jakarta Mail auto-falls back to the
                    // IMAP STATUS command for both counts (single round-trip,
                    // no folder state change).
                    val total = f.messageCount.coerceAtLeast(0)
                    val unread = f.unreadMessageCount.coerceAtLeast(0)
                    FolderInfo(f.fullName, unread, total)
                } catch (_: Throwable) {
                    FolderInfo(f.fullName, 0, 0)
                }
                info
            }
            .sortedWith(folderOrder())
    }

    /** Returns the newest {@code limit} messages from {@code folderName}. */
    fun listMessages(folderName: String, limit: Int = 50): List<MessageHeader> = withImap { store ->
        val folder = store.getFolder(folderName)
        folder.open(Folder.READ_ONLY)
        try {
            val total = folder.messageCount
            if (total == 0) return@withImap emptyList()
            val start = (total - limit + 1).coerceAtLeast(1)
            val msgs = folder.getMessages(start, total)
            // Without this fetch, every .from/.subject/.sentDate/.flags access
            // triggers its own IMAP FETCH round-trip. Over Tor that's ~30s for
            // 50 messages. Batching into a single FETCH drops it to ~1-2s.
            val fp = FetchProfile().apply {
                add(FetchProfile.Item.ENVELOPE)
                add(FetchProfile.Item.FLAGS)
                add(UIDFolder.FetchProfileItem.UID)
            }
            folder.fetch(msgs, fp)
            val uidFolder = folder as? com.sun.mail.imap.IMAPFolder
            val out = ArrayList<MessageHeader>(msgs.size)
            for (m in msgs.reversed()) {
                val uid = uidFolder?.getUID(m) ?: m.messageNumber.toLong()
                out.add(
                    MessageHeader(
                        uid = uid,
                        folder = folderName,
                        from = (m.from?.firstOrNull() as? InternetAddress)?.toString() ?: "<unknown>",
                        subject = m.subject ?: "(no subject)",
                        date = formatDate(m.sentDate ?: m.receivedDate),
                        unread = !m.flags.contains(Flags.Flag.SEEN)
                    )
                )
            }
            out
        } finally {
            if (folder.isOpen) folder.close(false)
        }
    }

    fun getMessage(folderName: String, uid: Long): MessageBody? = withImap { store ->
        val folder = store.getFolder(folderName)
        folder.open(Folder.READ_WRITE)  // READ_WRITE so we can mark as SEEN
        try {
            val uidFolder = folder as? com.sun.mail.imap.IMAPFolder
                ?: error("server folder is not IMAP")
            val msg = uidFolder.getMessageByUID(uid) ?: return@withImap null

            val plain = extractText(msg, "text/plain") ?: ""
            val html = extractText(msg, "text/html")

            // mark as read
            try { msg.setFlag(Flags.Flag.SEEN, true) } catch (_: Throwable) {}

            MessageBody(
                header = MessageHeader(
                    uid = uid,
                    folder = folderName,
                    from = (msg.from?.firstOrNull() as? InternetAddress)?.toString() ?: "",
                    subject = msg.subject ?: "(no subject)",
                    date = formatDate(msg.sentDate ?: msg.receivedDate),
                    unread = false
                ),
                to = (msg.allRecipients ?: emptyArray()).joinToString(", ") { (it as? InternetAddress)?.toString() ?: it.toString() },
                cc = "",
                plain = plain,
                html = html
            )
        } finally {
            if (folder.isOpen) folder.close(false)
        }
    }

    private fun extractText(part: Part, mime: String): String? {
        if (part.isMimeType(mime)) {
            return (part.content as? String)
        }
        if (part.isMimeType("multipart/*")) {
            val mp = part.content as? Multipart ?: return null
            for (i in 0 until mp.count) {
                val sub = mp.getBodyPart(i)
                val r = extractText(sub, mime)
                if (r != null) return r
            }
        }
        return null
    }

    // ─── SMTP ────────────────────────────────────────────────────────────

    fun sendMessage(
        toCsv: String,
        ccCsv: String,
        subject: String,
        bodyText: String
    ) {
        ensureTorReady()
        val props = smtpProps()
        val session = Session.getInstance(props, authenticator())
        val msg = MimeMessage(session)
        msg.setFrom(InternetAddress(account.email, account.displayName))
        msg.setRecipients(MimeMessage.RecipientType.TO, parseAddresses(toCsv))
        if (ccCsv.isNotBlank()) {
            msg.setRecipients(MimeMessage.RecipientType.CC, parseAddresses(ccCsv))
        }
        msg.subject = subject
        msg.sentDate = Date()

        // text/plain only for v0.1 — keeps the message simple to verify in
        // any client and matches the minimalist philosophy.
        val text = MimeBodyPart()
        text.setText(bodyText, "utf-8", "plain")
        val mp = MimeMultipart("alternative")
        mp.addBodyPart(text)
        msg.setContent(mp)
        msg.saveChanges()

        Transport.send(msg)
    }

    private fun parseAddresses(csv: String): Array<Address> =
        csv.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { InternetAddress(it) as Address }
            .toTypedArray()

    // ─── Plumbing ────────────────────────────────────────────────────────

    private fun ensureTorReady() {
        if (!TorBridge.isReady) {
            throw IllegalStateException(
                "tor not ready (status=${TorBridge.status}) — wait for [TOR: ON]"
            )
        }
    }

    private fun <T> withImap(block: (javax.mail.Store) -> T): T {
        ensureTorReady()
        val props = imapProps()
        val session = Session.getInstance(props, authenticator())
        val store = session.getStore("imap")  // protocol picked via props
        store.connect(account.imapHost, account.imapPort, account.username, account.password)
        try {
            return block(store)
        } finally {
            try { store.close() } catch (_: Throwable) {}
        }
    }

    private fun imapProps(): Properties {
        val p = Properties()
        if (account.imapUseStartTls) {
            p["mail.store.protocol"] = "imap"
            p["mail.imap.host"] = account.imapHost
            p["mail.imap.port"] = account.imapPort.toString()
            p["mail.imap.starttls.enable"] = "true"
            p["mail.imap.starttls.required"] = "true"
            p["mail.imap.ssl.checkserveridentity"] = "true"
        } else {
            p["mail.store.protocol"] = "imaps"
            p["mail.imaps.host"] = account.imapHost
            p["mail.imaps.port"] = account.imapPort.toString()
            p["mail.imaps.ssl.checkserveridentity"] = "true"
            p["mail.imap.ssl.enable"] = "true"
            p["mail.imap.ssl.checkserveridentity"] = "true"
        }
        p["mail.imap.connectiontimeout"] = TIMEOUT_MS
        p["mail.imap.timeout"] = TIMEOUT_MS
        p["mail.imaps.connectiontimeout"] = TIMEOUT_MS
        p["mail.imaps.timeout"] = TIMEOUT_MS
        applySocksProxy(p, "mail.imap")
        applySocksProxy(p, "mail.imaps")
        return p
    }

    private fun smtpProps(): Properties {
        val p = Properties()
        p["mail.smtp.host"] = account.smtpHost
        p["mail.smtp.port"] = account.smtpPort.toString()
        p["mail.smtp.auth"] = "true"
        if (account.smtpUseStartTls) {
            p["mail.transport.protocol"] = "smtp"
            p["mail.smtp.starttls.enable"] = "true"
            p["mail.smtp.starttls.required"] = "true"
            p["mail.smtp.ssl.checkserveridentity"] = "true"
        } else {
            p["mail.transport.protocol"] = "smtps"
            p["mail.smtps.host"] = account.smtpHost
            p["mail.smtps.port"] = account.smtpPort.toString()
            p["mail.smtps.auth"] = "true"
            p["mail.smtp.ssl.enable"] = "true"
            p["mail.smtps.ssl.checkserveridentity"] = "true"
        }
        p["mail.smtp.connectiontimeout"] = TIMEOUT_MS
        p["mail.smtp.timeout"] = TIMEOUT_MS
        applySocksProxy(p, "mail.smtp")
        applySocksProxy(p, "mail.smtps")
        return p
    }

    /**
     * Force all Jakarta Mail traffic for {@code protocolPrefix} through the
     * embedded Tor SOCKS5 (see TorBridge.SOCKS_HOST / SOCKS_PORT). Jakarta Mail uses Java's standard
     * Socks proxy support, which performs the DNS lookup remotely (SOCKS5
     * supports DOMAINNAME ATYP), so the mail server's hostname never leaks to
     * the device's DNS resolver.
     */
    private fun applySocksProxy(p: Properties, protocolPrefix: String) {
        p["$protocolPrefix.socks.host"] = TorBridge.SOCKS_HOST
        p["$protocolPrefix.socks.port"] = TorBridge.SOCKS_PORT.toString()
    }

    private fun authenticator() = object : Authenticator() {
        override fun getPasswordAuthentication(): PasswordAuthentication =
            PasswordAuthentication(account.username, account.password)
    }

    private fun formatDate(d: Date?): String {
        if (d == null) return ""
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(d)
    }

    /** Put INBOX first, drafts/sent/trash in a sensible order, then everything else alphabetically. */
    private fun folderOrder(): Comparator<FolderInfo> = Comparator { a, b ->
        rank(a.name).compareTo(rank(b.name)).let { if (it != 0) it
        else a.name.compareTo(b.name, ignoreCase = true) }
    }
    private fun rank(name: String): Int {
        val n = name.lowercase()
        return when {
            n == "inbox" -> 0
            n.contains("draft") -> 1
            n.contains("sent") -> 2
            n.contains("junk") || n.contains("spam") -> 3
            n.contains("trash") || n.contains("deleted") -> 4
            else -> 5
        }
    }

    companion object {
        private const val TIMEOUT_MS = "30000"
    }
}
