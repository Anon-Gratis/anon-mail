package gratis.anon.mail

import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

/**
 * Client for the anon.gratis webmail PGP-2FA API. All HTTP traffic is routed
 * through the embedded Tor SOCKS5 proxy (`TorBridge.SOCKS_HOST:PORT`); Java's
 * standard SOCKS5 support performs hostname resolution remotely so the mail
 * server's address is never looked up via the device resolver.
 */
object PgpApi {
    private const val BASE   = "https://anon.gratis/mail/api/2fa"
    private const val UA     = "AnonMail-Android"

    data class Challenge(val id: String, val encrypted: String)

    sealed class StartResult {
        data class Ok(val challenge: Challenge) : StartResult()
        object NoPubkeyEnrolled  : StartResult()    // server 412 — user must enrol via /mail/2fa/setup
        object InvalidCredentials: StartResult()    // server 401
        data class Err(val message: String) : StartResult()
    }

    sealed class VerifyResult {
        object Ok : VerifyResult()
        data class Err(val message: String) : VerifyResult()
    }

    fun start(user: String, password: String): StartResult = try {
        val form = enc("user", user) + "&" + enc("password", password)
        val (code, body) = post("$BASE/start", form)
        when (code) {
            200 -> {
                val o = JSONObject(body)
                StartResult.Ok(Challenge(o.getString("challenge_id"), o.getString("encrypted")))
            }
            401 -> StartResult.InvalidCredentials
            412 -> StartResult.NoPubkeyEnrolled
            else -> StartResult.Err(extractErr(body, code))
        }
    } catch (t: Throwable) {
        StartResult.Err(t.message ?: t::class.java.simpleName)
    }

    fun verify(user: String, password: String, challengeId: String, nonce: String): VerifyResult = try {
        val form = (enc("user", user) + "&" + enc("password", password)
                  + "&" + enc("challenge_id", challengeId)
                  + "&" + enc("nonce", nonce))
        val (code, body) = post("$BASE/verify", form)
        if (code == 200) VerifyResult.Ok else VerifyResult.Err(extractErr(body, code))
    } catch (t: Throwable) {
        VerifyResult.Err(t.message ?: t::class.java.simpleName)
    }

    private fun enc(key: String, value: String): String =
        URLEncoder.encode(key, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8")

    private fun extractErr(body: String, code: Int): String =
        try { JSONObject(body).optString("error", "HTTP $code") } catch (_: Throwable) { "HTTP $code" }

    private fun post(url: String, form: String): Pair<Int, String> {
        val proxy = Proxy(
            Proxy.Type.SOCKS,
            InetSocketAddress.createUnresolved(TorBridge.SOCKS_HOST, TorBridge.SOCKS_PORT)
        )
        val conn = URL(url).openConnection(proxy) as HttpsURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 30_000
            conn.readTimeout    = 60_000
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", UA)
            conn.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream
                         else (conn.errorStream ?: conn.inputStream)
            val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return code to text
        } finally {
            conn.disconnect()
        }
    }
}
