package com.star.chatfree

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * سجل الأدوات التي يستطيع الذكاء استدعاءها. كل أداة: اسم + وصف + شكل المعاملات + هل تحتاج تأكيد المستخدم.
 * أدوات الكتابة (GitHub) تطلب تأكيداً صريحاً دائماً؛ أدوات Drive/Gmail للقراءة فقط.
 * لا تظهر للذكاء إلا الأدوات المتصلة فعلاً.
 */
object ToolRegistry {

    data class Tool(val name: String, val group: String, val desc: String, val args: String, val confirm: Boolean = false)

    private val ALL = listOf(
        Tool("web_search", "web", "بحث في الويب", """{"query":"نص البحث"}"""),
        Tool("web_fetch", "web", "قراءة نص صفحة ويب من رابطها", """{"url":"https://..."}"""),

        Tool("github_whoami", "github", "اسم حساب GitHub المربوط والمستودع الافتراضي", "{}"),
        Tool("github_list_repos", "github", "مستودعات الحساب", "{}"),
        Tool("github_list_dir", "github", "محتويات مجلد في المستودع", """{"path":"app/src","ref":"main"}"""),
        Tool("github_read_file", "github", "قراءة ملف نصي", """{"path":"README.md","ref":"main"}"""),
        Tool("github_search_code", "github", "بحث في كود المستودع", """{"query":"كلمة"}"""),
        Tool("github_runs", "github", "آخر عمليات البناء (Actions)", "{}"),
        Tool("github_write_file", "github", "إنشاء/تعديل ملف (commit) — يحتاج موافقة", """{"path":"a.txt","content":"...","message":"وصف","ref":"فرع"}""", true),
        Tool("github_create_branch", "github", "إنشاء فرع — يحتاج موافقة", """{"name":"feature/x","from":"main"}""", true),
        Tool("github_create_pr", "github", "فتح Pull Request — يحتاج موافقة", """{"title":"...","head":"فرع","base":"main","body":"..."}""", true),
        Tool("github_build", "github", "تشغيل بناء Actions يدوياً — يحتاج موافقة", """{"ref":"main","workflow":"build.yml"}""", true),

        Tool("drive_search", "google", "بحث في ملفات Google Drive", """{"text":"كلمة","max":10}"""),
        Tool("drive_read", "google", "قراءة ملف نصي أو مستند من Drive", """{"file_id":"..."}"""),
        Tool("gmail_search", "google", "بحث في Gmail (صيغة بحث Gmail)", """{"query":"from:x newer_than:7d","max":10}"""),
        Tool("gmail_read", "google", "قراءة رسالة Gmail", """{"id":"..."}""")
    )

    fun available(c: Context): List<Tool> = ALL.filter {
        when (it.group) {
            "github" -> AppSettings.isConnected(c)
            "google" -> AppSettings.isGoogleConnected(c)
            else -> true
        }
    }

    fun find(c: Context, name: String): Tool? = available(c).firstOrNull { it.name == name }

    fun listJson(c: Context): String {
        val arr = JSONArray()
        available(c).forEach { arr.put(JSONObject().put("name", it.name).put("desc", it.desc).put("args", it.args)) }
        return arr.toString()
    }

    /** وصف عربي قصير لما سيُنفَّذ، يُعرض في نافذة الموافقة. */
    fun summary(c: Context, t: Tool, a: JSONObject): String {
        val repo = a.optString("repo").ifBlank { AppSettings.repo(c) }
        return when (t.name) {
            "github_write_file" -> "كتابة الملف ${a.optString("path")} (${a.optString("content").length} حرف)\nالمستودع: $repo\nالفرع: ${a.optString("ref").ifBlank { AppSettings.branch(c) }}\nالرسالة: ${a.optString("message")}"
            "github_create_branch" -> "إنشاء فرع ${a.optString("name")} من ${a.optString("from").ifBlank { AppSettings.branch(c) }}\nالمستودع: $repo"
            "github_create_pr" -> "فتح PR: ${a.optString("title")}\n${a.optString("head")} ← ${a.optString("base")}\nالمستودع: $repo"
            "github_build" -> "تشغيل البناء ${a.optString("workflow").ifBlank { "build.yml" }} على ${a.optString("ref").ifBlank { AppSettings.branch(c) }}\nالمستودع: $repo"
            else -> t.name
        }
    }

    private fun ok(data: Any): JSONObject = JSONObject().put("ok", true).put("data", data)
    private fun err(msg: String): JSONObject = JSONObject().put("ok", false).put("error", msg)
    private fun cap(s: String, n: Int = 20_000) = if (s.length > n) s.take(n) + "\n…[اقتُطع]" else s

    fun execute(c: Context, name: String, a: JSONObject): JSONObject = try {
        val gh = { GitHubClient(AppSettings.token(c)) }
        val repo = a.optString("repo").ifBlank { AppSettings.repo(c) }
        val ref = a.optString("ref").ifBlank { AppSettings.branch(c) }
        when (name) {
            "web_search" -> ok(WebTools.search(a.optString("query"), a.optInt("max", 8))
                .joinToString("\n\n") { "${it.title}\n${it.url}\n${it.snippet}" })
            "web_fetch" -> ok(WebTools.fetch(a.optString("url"), a.optInt("max_chars", 12_000)))

            "github_whoami" -> ok("${gh().loginSync()} — المستودع الافتراضي: ${AppSettings.repo(c)} (فرع ${AppSettings.branch(c)})")
            "github_list_repos" -> ok(gh().reposSync().joinToString("\n") { "${it.fullName} | ${it.defaultBranch} | ${if (it.isPrivate) "خاص" else "عام"}" })
            "github_list_dir" -> ok(gh().listDirSync(repo, a.optString("path"), ref).joinToString("\n") { "${it.type} | ${it.path}" })
            "github_read_file" -> ok(cap(gh().readFileSync(repo, a.optString("path"), ref).text))
            "github_search_code" -> ok(gh().searchCodeSync(repo, a.optString("query")).joinToString("\n").ifBlank { "لا نتائج" })
            "github_runs" -> ok(gh().latestRunsSync(repo).joinToString("\n") { "${it.id} | ${it.status} | ${it.conclusion} | ${it.branch} | ${it.title}" })
            "github_write_file" -> {
                val path = a.optString("path")
                require(path.isNotBlank()) { "path مطلوب" }
                val client = gh()
                val sha = runCatching { client.readFileSync(repo, path, ref).sha }.getOrNull()
                val commit = client.writeFileSync(repo, path, a.optString("content"), a.optString("message").ifBlank { "Update $path" }, ref, sha)
                ok("تم الحفظ — commit $commit")
            }
            "github_create_branch" -> {
                require(a.optString("name").isNotBlank()) { "name مطلوب" }
                gh().createBranchSync(repo, a.optString("name"), a.optString("from").ifBlank { AppSettings.branch(c) })
                ok("أُنشئ الفرع ${a.optString("name")}")
            }
            "github_create_pr" -> ok(gh().createPullRequestSync(
                repo, a.optString("title"), a.optString("head"), a.optString("base").ifBlank { AppSettings.branch(c) }, a.optString("body")
            ))
            "github_build" -> {
                gh().dispatchBuildSync(repo, a.optString("workflow").ifBlank { "build.yml" }, ref)
                ok("بدأ البناء على $ref")
            }

            "drive_search" -> ok(GoogleClient.driveSearch(c, a.optString("text"), a.optInt("max", 10)).joinToString("\n").ifBlank { "لا نتائج" })
            "drive_read" -> ok(GoogleClient.driveRead(c, a.optString("file_id"), a.optInt("max_chars", 12_000)))
            "gmail_search" -> ok(GoogleClient.gmailSearch(c, a.optString("query"), a.optInt("max", 10)).joinToString("\n").ifBlank { "لا نتائج" })
            "gmail_read" -> ok(GoogleClient.gmailRead(c, a.optString("id"), a.optInt("max_chars", 8_000)))
            else -> err("أداة غير معروفة: $name")
        }
    } catch (t: Throwable) {
        err(t.message ?: t.javaClass.simpleName)
    }
}
