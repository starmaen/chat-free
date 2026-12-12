package com.star.chatfree

import java.net.URL

/** أدوات الويب: بحث وجلب صفحة. تعمل من الطبقة الأصلية فلا تتأثر بحجب CORS في صفحة الشات. */
object WebTools {

    data class Hit(val title: String, val url: String, val snippet: String)

    fun search(query: String, max: Int = 8): List<Hit> {
        require(query.isNotBlank()) { "نص البحث فارغ" }
        val hits = runCatching { duckduckgo(query) }.getOrDefault(emptyList()).ifEmpty {
            runCatching { bing(query) }.getOrDefault(emptyList())
        }
        if (hits.isEmpty()) throw IllegalStateException("لم تُرجع محركات البحث نتائج الآن (قد تكون حجبت الطلب). جرّب صياغة أخرى أو أعد المحاولة.")
        return hits.take(max.coerceIn(1, 15))
    }

    private fun duckduckgo(q: String): List<Hit> {
        val r = Net.request(
            "GET", "https://html.duckduckgo.com/html/?q=${Net.enc(q)}",
            mapOf("User-Agent" to Net.BROWSER_UA, "Accept-Language" to "ar,en;q=0.8")
        )
        if (r.code != 200) return emptyList()
        val links = Regex("(?is)<a[^>]*class=\"[^\"]*result__a[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>").findAll(r.body).toList()
        val snippets = Regex("(?is)class=\"[^\"]*result__snippet[^\"]*\"[^>]*>(.*?)</a>").findAll(r.body).toList()
        return links.mapIndexedNotNull { i, m ->
            var href = Net.decodeEntities(m.groupValues[1])
            if (href.startsWith("//")) href = "https:$href"
            val uddg = Regex("[?&]uddg=([^&]+)").find(href)?.groupValues?.get(1)
            if (uddg != null) href = Net.formDecode(uddg)
            if (!href.startsWith("http")) return@mapIndexedNotNull null
            Hit(Net.stripTags(m.groupValues[2]), href, snippets.getOrNull(i)?.let { Net.stripTags(it.groupValues[1]) }.orEmpty())
        }
    }

    private fun bing(q: String): List<Hit> {
        val r = Net.request(
            "GET", "https://www.bing.com/search?q=${Net.enc(q)}&setlang=ar",
            mapOf("User-Agent" to Net.BROWSER_UA)
        )
        if (r.code != 200) return emptyList()
        return Regex("(?is)<li class=\"b_algo\".*?<h2><a href=\"([^\"]+)\"[^>]*>(.*?)</a></h2>(.*?)</li>").findAll(r.body).mapNotNull { m ->
            val href = Net.decodeEntities(m.groupValues[1])
            if (!href.startsWith("http")) return@mapNotNull null
            val snip = Regex("(?is)<p[^>]*>(.*?)</p>").find(m.groupValues[3])?.groupValues?.get(1)?.let { Net.stripTags(it) }.orEmpty()
            Hit(Net.stripTags(m.groupValues[2]), href, snip)
        }.toList()
    }

    fun fetch(url: String, maxChars: Int): String {
        val clean = url.trim()
        require(clean.isNotBlank()) { "الرابط فارغ" }
        val r = Net.request(
            "GET", URL(clean).toString(),
            mapOf("User-Agent" to Net.BROWSER_UA, "Accept" to "text/html,text/plain,application/json;q=0.9,*/*;q=0.5", "Accept-Language" to "ar,en;q=0.8"),
            publicOnly = true
        )
        if (r.code !in 200..299) throw IllegalStateException("الموقع أعاد HTTP ${r.code}")
        val ct = r.contentType.lowercase()
        val text = when {
            ct.contains("html") || ct.isEmpty() -> Net.htmlToText(r.body)
            ct.startsWith("text/") || ct.contains("json") || ct.contains("xml") -> r.body
            else -> throw IllegalStateException("نوع المحتوى غير نصي ($ct)")
        }
        val cap = maxChars.coerceIn(500, 20_000)
        return if (text.length > cap) text.take(cap) + "\n…[اقتُطع]" else text
    }
}
