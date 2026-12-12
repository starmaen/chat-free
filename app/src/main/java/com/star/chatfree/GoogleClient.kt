package com.star.chatfree

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * موصّل Google (Drive + Gmail) للقراءة فقط.
 * الربط: OAuth لتطبيق «Desktop» مع PKCE وعنوان إعادة توجيه محلي (127.0.0.1) — لا يحتاج بصمة توقيع ولا مكتبات.
 * المستخدم ينشئ معرّف عميل في Google Cloud مرة واحدة (الخطوات في شاشة الإعدادات).
 */
object GoogleClient {
    private const val AUTH = "https://accounts.google.com/o/oauth2/v2/auth"
    private const val TOKEN = "https://oauth2.googleapis.com/token"
    private const val SCOPES =
        "openid email https://www.googleapis.com/auth/drive.readonly https://www.googleapis.com/auth/gmail.readonly"
    private val main = Handler(Looper.getMainLooper())

    private fun randomString(bytes: Int): String {
        val b = ByteArray(bytes)
        SecureRandom().nextBytes(b)
        return Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun form(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { "${Net.enc(it.first)}=${Net.enc(it.second)}" }

    /** يبدأ الربط: يفتح المتصفح ويستقبل الرمز على منفذ محلي مؤقت ثم يبدّله برموز ويتحقق من البريد. */
    fun startAuth(activity: Activity, onDone: (Result<String>) -> Unit) {
        val id = AppSettings.googleClientId(activity)
        val secret = AppSettings.googleClientSecret(activity)
        if (id.isBlank() || secret.isBlank()) {
            onDone(Result.failure(IllegalStateException("أدخل Client ID وClient Secret أولاً")))
            return
        }
        val server = try {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        } catch (t: Throwable) {
            onDone(Result.failure(t)); return
        }
        val redirect = "http://127.0.0.1:${server.localPort}"
        val verifier = randomString(48)
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val state = randomString(16)
        val url = AUTH + "?" + form(
            "client_id" to id, "redirect_uri" to redirect, "response_type" to "code", "scope" to SCOPES,
            "code_challenge" to challenge, "code_challenge_method" to "S256", "state" to state,
            "access_type" to "offline", "prompt" to "consent"
        )
        Thread {
            val result = runCatching {
                activity.runOnUiThread {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
                server.soTimeout = 240_000
                var code: String? = null
                server.use { srv ->
                    srv.accept().use { sock ->
                        val line = sock.getInputStream().bufferedReader().readLine().orEmpty()
                        val query = line.substringAfter("GET /", "").substringBefore(" HTTP").substringAfter("?", "")
                        val params = query.split('&').filter { it.contains('=') }
                            .associate { Net.formDecode(it.substringBefore('=')) to Net.formDecode(it.substringAfter('=')) }
                        val ok = params["state"] == state && !params["code"].isNullOrBlank()
                        val html = if (ok) "تم الربط بنجاح. ارجع إلى تطبيق Chat Free." else "فشل الربط: ${params["error"] ?: "طلب غير صالح"}"
                        val bytes = ("<html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width'></head>" +
                            "<body style='font-family:sans-serif;text-align:center;padding:40px'><h3>$html</h3></body></html>").toByteArray(Charsets.UTF_8)
                        sock.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(bytes); flush()
                        }
                        if (ok) code = params["code"] else throw IllegalStateException(params["error"] ?: "رفض المستخدم أو حالة غير مطابقة")
                    }
                }
                val r = Net.request(
                    "POST", TOKEN, mapOf("Content-Type" to "application/x-www-form-urlencoded"),
                    form(
                        "code" to code!!, "client_id" to id, "client_secret" to secret, "redirect_uri" to redirect,
                        "grant_type" to "authorization_code", "code_verifier" to verifier
                    )
                )
                val o = JSONObject(r.body)
                if (r.code != 200) throw IllegalStateException(o.optString("error_description", o.optString("error", "HTTP ${r.code}")))
                AppSettings.setGoogleTokens(
                    activity, o.getString("access_token"),
                    System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000, o.optString("refresh_token")
                )
                if (AppSettings.googleRefresh(activity).isBlank()) throw IllegalStateException("لم يُرجع Google رمز تحديث؛ أعد الربط")
                val info = Net.request("GET", "https://openidconnect.googleapis.com/v1/userinfo", mapOf("Authorization" to "Bearer ${o.getString("access_token")}"))
                val email = JSONObject(info.body).optString("email")
                if (email.isBlank()) throw IllegalStateException("تعذّر التحقق من بريد الحساب")
                AppSettings.setGoogleEmail(activity, email)
                email
            }
            main.post { onDone(result) }
        }.start()
    }

    /** رمز وصول صالح (يُجدَّد تلقائياً برمز التحديث). */
    fun accessToken(c: Context): String {
        if (AppSettings.googleRefresh(c).isBlank()) throw IllegalStateException("حساب Google غير مربوط — افتح الإعدادات")
        if (AppSettings.googleAccess(c).isNotBlank() && AppSettings.googleExpires(c) - 60_000 > System.currentTimeMillis()) {
            return AppSettings.googleAccess(c)
        }
        val r = Net.request(
            "POST", TOKEN, mapOf("Content-Type" to "application/x-www-form-urlencoded"),
            form(
                "client_id" to AppSettings.googleClientId(c), "client_secret" to AppSettings.googleClientSecret(c),
                "refresh_token" to AppSettings.googleRefresh(c), "grant_type" to "refresh_token"
            )
        )
        val o = JSONObject(r.body)
        if (r.code != 200) throw IllegalStateException("فشل تجديد جلسة Google: ${o.optString("error_description", o.optString("error"))} — أعد الربط")
        val token = o.getString("access_token")
        AppSettings.setGoogleTokens(c, token, System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000, null)
        return token
    }

    private fun get(c: Context, url: String): String {
        val r = Net.request("GET", url, mapOf("Authorization" to "Bearer ${accessToken(c)}", "Accept" to "application/json"))
        if (r.code !in 200..299) throw IllegalStateException("Google ${r.code}: ${r.body.take(250)}")
        return r.body
    }

    // ---------- Drive ----------

    fun driveSearch(c: Context, text: String, max: Int): List<String> {
        val safe = text.replace("\\", "\\\\").replace("'", "\\'")
        val q = if (text.isBlank()) "trashed=false" else "fullText contains '$safe' and trashed=false"
        val url = "https://www.googleapis.com/drive/v3/files?q=${Net.enc(q)}&pageSize=${max.coerceIn(1, 20)}" +
            "&orderBy=modifiedTime%20desc&fields=${Net.enc("files(id,name,mimeType,modifiedTime,size)")}"
        val arr = JSONObject(get(c, url)).getJSONArray("files")
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            "${o.optString("id")} | ${o.optString("name")} | ${o.optString("mimeType")} | ${o.optString("modifiedTime")}"
        }
    }

    fun driveRead(c: Context, id: String, maxChars: Int): String {
        val fid = Net.enc(id)
        val meta = JSONObject(get(c, "https://www.googleapis.com/drive/v3/files/$fid?fields=name,mimeType,size"))
        val mime = meta.optString("mimeType")
        val body = when {
            mime == "application/vnd.google-apps.spreadsheet" ->
                get(c, "https://www.googleapis.com/drive/v3/files/$fid/export?mimeType=${Net.enc("text/csv")}")
            mime.startsWith("application/vnd.google-apps.") && mime != "application/vnd.google-apps.folder" ->
                get(c, "https://www.googleapis.com/drive/v3/files/$fid/export?mimeType=${Net.enc("text/plain")}")
            mime.startsWith("text/") || mime == "application/json" || mime == "application/xml" ->
                get(c, "https://www.googleapis.com/drive/v3/files/$fid?alt=media")
            else -> throw IllegalStateException("نوع الملف غير نصي ($mime) — لا يمكن قراءته")
        }
        val cap = maxChars.coerceIn(500, 20_000)
        val text = if (body.length > cap) body.take(cap) + "\n…[اقتُطع]" else body
        return "# ${meta.optString("name")}\n$text"
    }

    // ---------- Gmail ----------

    fun gmailSearch(c: Context, query: String, max: Int): List<String> {
        val n = max.coerceIn(1, 10)
        val list = JSONObject(get(c, "https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=$n&q=${Net.enc(query)}"))
        val msgs = list.optJSONArray("messages") ?: return emptyList()
        return (0 until msgs.length()).map { i ->
            val id = msgs.getJSONObject(i).optString("id")
            val m = JSONObject(get(c, "https://gmail.googleapis.com/gmail/v1/users/me/messages/$id?format=metadata" +
                "&metadataHeaders=From&metadataHeaders=Subject&metadataHeaders=Date"))
            val headers = m.optJSONObject("payload")?.optJSONArray("headers") ?: JSONArray()
            fun h(name: String): String = (0 until headers.length()).map { headers.getJSONObject(it) }
                .firstOrNull { it.optString("name").equals(name, true) }?.optString("value").orEmpty()
            "$id | ${h("From")} | ${h("Subject")} | ${h("Date")} | ${Net.decodeEntities(m.optString("snippet"))}"
        }
    }

    fun gmailRead(c: Context, id: String, maxChars: Int): String {
        val m = JSONObject(get(c, "https://gmail.googleapis.com/gmail/v1/users/me/messages/${Net.enc(id)}?format=full"))
        val payload = m.optJSONObject("payload") ?: throw IllegalStateException("رسالة فارغة")
        val headers = payload.optJSONArray("headers") ?: JSONArray()
        fun h(name: String): String = (0 until headers.length()).map { headers.getJSONObject(it) }
            .firstOrNull { it.optString("name").equals(name, true) }?.optString("value").orEmpty()
        fun decode(data: String): String = String(Base64.decode(data, Base64.URL_SAFE), Charsets.UTF_8)
        fun find(part: JSONObject, mime: String): String? {
            if (part.optString("mimeType") == mime) {
                val data = part.optJSONObject("body")?.optString("data").orEmpty()
                if (data.isNotBlank()) return decode(data)
            }
            val parts = part.optJSONArray("parts") ?: return null
            for (i in 0 until parts.length()) find(parts.getJSONObject(i), mime)?.let { return it }
            return null
        }
        val text = find(payload, "text/plain") ?: find(payload, "text/html")?.let { Net.htmlToText(it) } ?: m.optString("snippet")
        val cap = maxChars.coerceIn(500, 20_000)
        val body = if (text.length > cap) text.take(cap) + "\n…[اقتُطع]" else text
        return "From: ${h("From")}\nTo: ${h("To")}\nDate: ${h("Date")}\nSubject: ${h("Subject")}\n\n$body"
    }
}
