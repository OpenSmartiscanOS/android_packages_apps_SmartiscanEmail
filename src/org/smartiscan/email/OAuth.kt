package org.smartiscan.email

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

class OAuthReturn : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        intent.data?.let { OAuth.receive(it) }
        finish()
    }
}

object OAuth {
    private const val REDIRECT = "org.smartiscan.email://oauth/callback"

    private class Flow(
        val user: String,
        val id: String,
        val state: String,
        val verifier: String,
        val created: Long,
        val result: (Result<String>) -> Unit,
    )

    private var pending: Flow? = null

    private fun token(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

    private fun random() = token(ByteArray(32).also { SecureRandom().nextBytes(it) })

    private fun google(user: String) =
        user.substringAfterLast('@').lowercase() in listOf("gmail.com", "googlemail.com")

    private const val MS = "https://login.microsoftonline.com/common/oauth2/v2.0/"

    fun begin(activity: Activity, user: String, id: String, result: (Result<String>) -> Unit) {
        require(
            user.substringAfterLast('@').lowercase() in
                setOf("gmail.com", "googlemail.com", "outlook.com", "hotmail.com", "live.com")
        )
        require(id.matches(Regex("[A-Za-z0-9_.-]{3,256}")))
        val flow = Flow(user, id, random(), random(), SystemClock.elapsedRealtime(), result)
        val challenge =
            token(MessageDigest.getInstance("SHA-256").digest(flow.verifier.toByteArray()))
        val uri =
            Uri.parse(
                    if (google(user)) "https://accounts.google.com/o/oauth2/v2/auth"
                    else MS + "authorize"
                )
                .buildUpon()
                .appendQueryParameter("client_id", id)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("redirect_uri", REDIRECT)
                .appendQueryParameter("state", flow.state)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter(
                    "scope",
                    if (google(user)) "https://mail.google.com/"
                    else
                        "offline_access https://outlook.office.com/IMAP.AccessAsUser.All https://outlook.office.com/SMTP.Send",
                )
        if (google(user)) uri.appendQueryParameter("access_type", "offline")
        pending = flow
        activity.startActivity(
            Intent(Intent.ACTION_VIEW, uri.build()).addCategory(Intent.CATEGORY_BROWSABLE)
        )
    }

    fun receive(uri: Uri) {
        val flow = pending ?: return
        if (
            uri.toString().substringBefore('?') != REDIRECT ||
                uri.getQueryParameter("state") != flow.state
        )
            return
        pending = null
        val code = uri.getQueryParameter("code")
        network.execute {
            flow.result(
                runCatching {
                    require(
                        code != null &&
                            code.length <= 4096 &&
                            SystemClock.elapsedRealtime() - flow.created < 600000
                    )
                    exchange(
                        flow.user,
                        flow.id,
                        mapOf(
                            "code" to code,
                            "code_verifier" to flow.verifier,
                            "grant_type" to "authorization_code",
                            "redirect_uri" to REDIRECT,
                        ),
                    )
                }
            )
        }
    }

    private fun exchange(user: String, id: String, fields: Map<String, String>): String {
        val url = if (google(user)) "https://oauth2.googleapis.com/token" else MS + "token"
        val conn = URL(url).openConnection() as HttpsURLConnection
        try {
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.instanceFollowRedirects = false
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            val body =
                (fields + ("client_id" to id)).entries.joinToString("&") {
                    it.key + "=" + URLEncoder.encode(it.value, "UTF-8")
                }
            conn.outputStream.use { it.write(body.toByteArray()) }
            check(conn.responseCode == 200)
            val j = JSONObject(String(conn.inputStream.limited(65536)))
            return JSONObject()
                .put("id", id)
                .put("access", j.getString("access_token"))
                .put("refresh", j.optString("refresh_token", fields["refresh_token"].orEmpty()))
                .put(
                    "expiry",
                    System.currentTimeMillis() +
                        1000L * j.optLong("expires_in", 3600).coerceIn(60, 86400),
                )
                .toString()
        } finally {
            conn.disconnect()
        }
    }

    fun active(store: Store, id: Long, p: Profile): Profile {
        if (!p.oauth) return p
        var j = JSONObject(p.secret)
        if (j.getLong("expiry") < System.currentTimeMillis() + 60000) {
            val value =
                exchange(
                    p.address,
                    j.getString("id"),
                    mapOf(
                        "grant_type" to "refresh_token",
                        "refresh_token" to j.getString("refresh"),
                    ),
                )
            store.option(id, "secret", Vault.seal(p.address, value))
            j = JSONObject(value)
        }
        return Profile(
            p.address,
            j.getString("access"),
            p.incoming,
            p.outgoing,
            p.pop,
            true,
            p.anchor,
            p.name,
            p.note,
        )
    }
}
