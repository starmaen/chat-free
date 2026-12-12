package com.star.chatfree

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/** طبقة شبكة صغيرة بلا اعتماديات: لا CORS هنا لأن الطلبات تخرج من الطبقة الأصلية لا من الصفحة. */
object Net {
    const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"

    class Response(val code: Int, val body: String, val contentType: String, val finalUrl: String)

    fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    /** يرفض العناوين المحلية/الخاصة كي لا يُستخدم الذكاء للوصول إلى شبكة الجهاز (SSRF). */
    fun assertPublic(url: URL) {
        require(url.protocol == "https" || url.protocol == "http") { "الرابط يجب أن يبدأ بـ http أو https" }
        val host = url.host.orEmpty()
        require(host.isNotBlank()) { "رابط بلا نطاق" }
        for (a in InetAddress.getAllByName(host)) {
            require(!(a.isAnyLocalAddress || a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress)) {
                "العنوان داخلي ومحظور"
            }
        }
    }

    /**
     * طلب HTTP عام. [publicOnly] = true للروابط التي يختارها الذكاء (يتحقق من كل تحويلة يدوياً).
     * الجسم يُقرأ حتى [maxBytes] فقط.
     */
    fun request(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        publicOnly: Boolean = false,
        maxBytes: Int = 1_500_000,
        timeoutMs: Int = 20_000
    ): Response {
        var current = url
        var hops = 0
        while (true) {
            val u = URL(current)
            if (publicOnly) assertPublic(u)
            val conn = u.openConnection() as HttpURLConnection
            try {
                conn.requestMethod = method
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.instanceFollowRedirects = false
                headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                if (body != null && hops == 0) {
                    conn.doOutput = true
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                if (code in 300..399 && hops < 4) {
                    val loc = conn.getHeaderField("Location")
                    if (!loc.isNullOrBlank()) {
                        current = URL(u, loc).toString()
                        hops++
                        continue
                    }
                }
                val stream = if (code in 200..399) conn.inputStream else conn.errorStream
                val out = ByteArrayOutputStream()
                if (stream != null) stream.use { s ->
                    val buf = ByteArray(8192)
                    while (out.size() < maxBytes) {
                        val n = s.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
                val ct = conn.contentType.orEmpty()
                val cs = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(ct)?.groupValues?.get(1)
                val text = String(out.toByteArray(), runCatching { charset(cs ?: "UTF-8") }.getOrDefault(Charsets.UTF_8))
                return Response(code, text, ct, current)
            } finally {
                conn.disconnect()
            }
        }
    }

    fun decodeEntities(s: String): String = s
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'").replace("&nbsp;", " ")

    fun stripTags(html: String): String =
        decodeEntities(html.replace(Regex("<[^>]+>"), "")).replace(Regex("\\s+"), " ").trim()

    fun htmlToText(html: String): String {
        var h = html
        h = h.replace(Regex("(?is)<(script|style|noscript|svg|head)[^>]*>.*?</\\1>"), " ")
        h = h.replace(Regex("(?i)<(br|/p|/div|/li|/h[1-6]|/tr)[^>]*>"), "\n")
        h = h.replace(Regex("<[^>]+>"), " ")
        h = decodeEntities(h)
        return h.lines().map { it.replace(Regex("[ \\t]+"), " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }

    fun formDecode(v: String): String = URLDecoder.decode(v, "UTF-8")
}
