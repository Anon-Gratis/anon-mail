package gratis.anon.mail

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject

/**
 * Multi-account mail store backed by EncryptedSharedPreferences (AES-256-GCM
 * with the key kept in the Android Keystore, hardware-backed where the device
 * supports it).
 *
 *   accounts_json  — JSON array of [Account]s, keyed by email (which is the
 *                    natural unique id; the local IMAP login user is the
 *                    email itself).
 *   active_id      — email of the currently-active account.
 *
 * On first launch after upgrading from v0.6.x or earlier (single-account
 * format), the legacy keys ("email", "name", "pass", "imap_*", "smtp_*") are
 * lifted into a one-item accounts_json list and then removed.
 */
class AccountStore(context: Context) {

    private val prefs: SharedPreferences = run {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "anon_mail_account",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    init {
        migrateLegacyIfNeeded()
    }

    data class Account(
        val email: String,
        val displayName: String,
        val password: String,
        val imapHost: String,
        val imapPort: Int,
        val imapUseStartTls: Boolean,
        val smtpHost: String,
        val smtpPort: Int,
        val smtpUseStartTls: Boolean
    ) {
        val username: String get() = email
    }

    /** True if at least one account is configured. */
    fun hasAccount(): Boolean = list().isNotEmpty()

    /** All accounts, in the order they were added. */
    fun list(): List<Account> {
        val raw = prefs.getString(KEY_ACCOUNTS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i -> decode(arr.getJSONObject(i)) }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** Currently-active account, or the first account if no active is set. */
    fun load(): Account? {
        val all = list()
        if (all.isEmpty()) return null
        val activeId = prefs.getString(KEY_ACTIVE, null)
        return all.firstOrNull { it.email == activeId } ?: all.first()
    }

    /** Email of the currently-active account. */
    fun activeId(): String? = load()?.email

    /** Add a new account, or replace an existing one with the same email.
     *  The added/updated account also becomes active. */
    fun save(a: Account) {
        val current = list().toMutableList()
        val idx = current.indexOfFirst { it.email == a.email }
        if (idx >= 0) current[idx] = a else current.add(a)
        writeList(current)
        prefs.edit().putString(KEY_ACTIVE, a.email).apply()
    }

    /** Make the account with this email active. No-op if not present. */
    fun setActive(email: String) {
        if (list().any { it.email == email }) {
            prefs.edit().putString(KEY_ACTIVE, email).apply()
        }
    }

    /** Remove the account with this email. If it was active, fall back to the
     *  first remaining account (or clear active if none left). */
    fun remove(email: String) {
        val current = list().filterNot { it.email == email }
        writeList(current)
        if (prefs.getString(KEY_ACTIVE, null) == email) {
            val next = current.firstOrNull()?.email
            prefs.edit().apply {
                if (next != null) putString(KEY_ACTIVE, next) else remove(KEY_ACTIVE)
            }.apply()
        }
    }

    /** Wipe ALL accounts and active state. Used by the panic receiver. */
    fun wipe() {
        prefs.edit().clear().apply()
    }

    // ── internals ───────────────────────────────────────────────────────────

    private fun writeList(items: List<Account>) {
        val arr = JSONArray()
        for (a in items) arr.put(encode(a))
        prefs.edit().putString(KEY_ACCOUNTS, arr.toString()).apply()
    }

    private fun encode(a: Account): JSONObject = JSONObject().apply {
        put("email", a.email)
        put("displayName", a.displayName)
        put("password", a.password)
        put("imapHost", a.imapHost)
        put("imapPort", a.imapPort)
        put("imapUseStartTls", a.imapUseStartTls)
        put("smtpHost", a.smtpHost)
        put("smtpPort", a.smtpPort)
        put("smtpUseStartTls", a.smtpUseStartTls)
    }

    private fun decode(o: JSONObject) = Account(
        email = o.getString("email"),
        displayName = o.getString("displayName"),
        password = o.getString("password"),
        imapHost = o.getString("imapHost"),
        imapPort = o.getInt("imapPort"),
        imapUseStartTls = o.getBoolean("imapUseStartTls"),
        smtpHost = o.getString("smtpHost"),
        smtpPort = o.getInt("smtpPort"),
        smtpUseStartTls = o.getBoolean("smtpUseStartTls")
    )

    private fun migrateLegacyIfNeeded() {
        if (prefs.contains(KEY_ACCOUNTS)) return
        if (!prefs.contains(KEY_LEGACY_EMAIL)) return
        val legacy = Account(
            email = prefs.getString(KEY_LEGACY_EMAIL, "") ?: "",
            displayName = prefs.getString(KEY_LEGACY_NAME, "") ?: "",
            password = prefs.getString(KEY_LEGACY_PASS, "") ?: "",
            imapHost = prefs.getString(KEY_LEGACY_IMAP_HOST, "") ?: "",
            imapPort = prefs.getInt(KEY_LEGACY_IMAP_PORT, 993),
            imapUseStartTls = prefs.getBoolean(KEY_LEGACY_IMAP_STARTTLS, false),
            smtpHost = prefs.getString(KEY_LEGACY_SMTP_HOST, "") ?: "",
            smtpPort = prefs.getInt(KEY_LEGACY_SMTP_PORT, 465),
            smtpUseStartTls = prefs.getBoolean(KEY_LEGACY_SMTP_STARTTLS, false)
        )
        writeList(listOf(legacy))
        prefs.edit()
            .putString(KEY_ACTIVE, legacy.email)
            .remove(KEY_LEGACY_EMAIL)
            .remove(KEY_LEGACY_NAME)
            .remove(KEY_LEGACY_PASS)
            .remove(KEY_LEGACY_IMAP_HOST)
            .remove(KEY_LEGACY_IMAP_PORT)
            .remove(KEY_LEGACY_IMAP_STARTTLS)
            .remove(KEY_LEGACY_SMTP_HOST)
            .remove(KEY_LEGACY_SMTP_PORT)
            .remove(KEY_LEGACY_SMTP_STARTTLS)
            .apply()
    }

    companion object {
        // v0.7+ multi-account keys.
        private const val KEY_ACCOUNTS = "accounts_json"
        private const val KEY_ACTIVE   = "active_id"

        // Legacy single-account keys (v0.6 and earlier) — read once for migration.
        private const val KEY_LEGACY_EMAIL         = "email"
        private const val KEY_LEGACY_NAME          = "name"
        private const val KEY_LEGACY_PASS          = "pass"
        private const val KEY_LEGACY_IMAP_HOST     = "imap_host"
        private const val KEY_LEGACY_IMAP_PORT     = "imap_port"
        private const val KEY_LEGACY_IMAP_STARTTLS = "imap_starttls"
        private const val KEY_LEGACY_SMTP_HOST     = "smtp_host"
        private const val KEY_LEGACY_SMTP_PORT     = "smtp_port"
        private const val KEY_LEGACY_SMTP_STARTTLS = "smtp_starttls"

        /**
         * Sensible auto-fill defaults for the manual setup tab. For an
         * unfamiliar domain we guess `mail.<domain>` with IMAPS:993 + SMTPS:465.
         */
        fun defaultsFor(email: String): Account {
            val domain = email.substringAfter('@', missingDelimiterValue = "")
                .ifEmpty { "localhost" }
            return Account(
                email = email,
                displayName = email.substringBefore('@'),
                password = "",
                imapHost = "mail.$domain",
                imapPort = 993,
                imapUseStartTls = false,
                smtpHost = "mail.$domain",
                smtpPort = 465,
                smtpUseStartTls = false
            )
        }

        // ── Platform-specific (anon.gratis) server config ──────────────────
        const val ANON_DOMAIN = "anon.gratis"
        const val ANON_IMAP_HOST = "anon.gratis"
        const val ANON_IMAP_PORT = 993        // IMAPS, implicit TLS
        const val ANON_IMAP_STARTTLS = false
        const val ANON_SMTP_HOST = "anon.gratis"
        const val ANON_SMTP_PORT = 587        // submission, STARTTLS
        const val ANON_SMTP_STARTTLS = true

        /**
         * Build an Account for an @anon.gratis user from just the local-part,
         * password, and display name. Server config is fixed.
         */
        fun forAnonGratis(localpart: String, password: String, displayName: String): Account {
            return Account(
                email = "$localpart@$ANON_DOMAIN",
                displayName = displayName,
                password = password,
                imapHost = ANON_IMAP_HOST,
                imapPort = ANON_IMAP_PORT,
                imapUseStartTls = ANON_IMAP_STARTTLS,
                smtpHost = ANON_SMTP_HOST,
                smtpPort = ANON_SMTP_PORT,
                smtpUseStartTls = ANON_SMTP_STARTTLS
            )
        }
    }
}
