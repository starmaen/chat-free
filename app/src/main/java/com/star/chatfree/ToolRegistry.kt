package com.star.chatfree

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * سجل الأدوات التي يستطيع الذكاء استدعاءها: ويب، GitHub، مساحة عمل محلية (ملفات)، Google.
 * - القراءة والكتابة داخل مساحة العمل المحلية بلا تأكيد (معزولة عن ملفات الجهاز).
 * - كل ما يغيّر GitHub أو يحذف يطلب موافقتك في نافذة أصلية.
 * - لا تُعرض للذكاء إلا الأدوات المتصلة فعلاً.
 */
object ToolRegistry {

    /** وقت آخر رفع/تشغيل لكل فرع؛ تعتمد عليه مراقبة البناء كي لا تقرأ نتيجة تشغيلة أقدم. */
    private val lastPush = java.util.concurrent.ConcurrentHashMap<String, Long>()

    data class Tool(val name: String, val group: String, val desc: String, val args: String, val confirm: Boolean = false)

    private val ALL = listOf(
        Tool("web_search", "web", "بحث في الويب", """{"query":"نص"}"""),
        Tool("web_fetch", "web", "قراءة نص صفحة ويب", """{"url":"https://...","max_chars":12000}"""),

        Tool("fs_tree", "fs", "شجرة ملفات مساحة العمل المحلية", """{"path":".","depth":3}"""),
        Tool("fs_list", "fs", "محتويات مجلد", """{"path":"."}"""),
        Tool("fs_read", "fs", "قراءة ملف (اطلب نطاق أسطر للملفات الكبيرة)", """{"path":"proj/a.kt","start_line":1,"end_line":200}"""),
        Tool("fs_write", "fs", "كتابة ملف كاملاً (ينشئ المجلدات)", """{"path":"proj/a.kt","content":"..."}"""),
        Tool("fs_replace", "fs", "استبدال نص حرفي داخل ملف (للتعديلات الصغيرة)", """{"path":"proj/a.kt","old":"...","new":"...","all":false}"""),
        Tool("fs_search", "fs", "بحث في ملفات مساحة العمل", """{"query":"كلمة","path":".","regex":false}"""),
        Tool("fs_delete", "fs", "حذف ملف/مجلد من مساحة العمل — يحتاج موافقة", """{"path":"proj/old.kt"}""", true),

        Tool("github_whoami", "github", "حساب GitHub والمستودع الافتراضي", "{}"),
        Tool("github_list_repos", "github", "مستودعات الحساب", "{}"),
        Tool("github_list_dir", "github", "محتويات مجلد في المستودع (بلا تنزيل)", """{"path":"app/src","ref":"main"}"""),
        Tool("github_read_file", "github", "قراءة ملف من المستودع مباشرة", """{"path":"README.md","ref":"main","start_line":1,"end_line":200}"""),
        Tool("github_search_code", "github", "بحث في كود المستودع", """{"query":"كلمة"}"""),
        Tool("github_runs", "github", "آخر عمليات البناء", "{}"),
        Tool("github_failed_logs", "github", "سبب فشل البناء: الخطوة الفاشلة وأسطر الأخطاء (الأحدث إن لم تحدد run_id)", """{"run_id":""}"""),
        Tool("github_clone", "github", "تنزيل المستودع إلى مساحة العمل (يستبدل الملفات المتعارضة) — يحتاج موافقة", """{"ref":"main","dir":"chat-free"}""", true),
        Tool("workspace_diff", "github", "ما الذي تغيّر محلياً مقارنةً بفرع في GitHub (بلا رفع)", """{"dir":"chat-free","branch":"main"}"""),
        Tool("workspace_push", "github", "رفع التغييرات من مجلد في مساحة العمل إلى فرع (ينشئه إن لم يوجد) بـ commit واحد — يحتاج موافقة", """{"dir":"chat-free","branch":"fix/x","base":"main","message":"وصف"}""", true),
        Tool("github_write_file", "github", "تعديل ملف واحد مباشرة على GitHub — يحتاج موافقة", """{"path":"a.txt","content":"...","message":"وصف","ref":"فرع"}""", true),
        Tool("github_create_branch", "github", "إنشاء فرع — يحتاج موافقة", """{"name":"feature/x","from":"main"}""", true),
        Tool("github_create_pr", "github", "فتح Pull Request ويعيد رقمه — يحتاج موافقة", """{"title":"...","head":"فرع","base":"main","body":"..."}""", true),
        Tool("github_wait_build", "github", "مراقبة البناء حتى ينتهي: يعيد النجاح أو سبب الفشل وأسطر الأخطاء (قد يستغرق دقائق)", """{"branch":"fix/x","timeout":540,"run_id":""}"""),
        Tool("github_merge_pr", "github", "دمج PR في الرئيسي — يرفض تلقائياً ما لم ينجح البناء كاملاً — يحتاج موافقة", """{"number":12,"method":"squash"}""", true),
        Tool("github_build", "github", "تشغيل بناء Actions يدوياً — يحتاج موافقة", """{"ref":"main","workflow":"build.yml"}""", true),

        Tool("drive_search", "google", "بحث في Google Drive", """{"text":"كلمة","max":10}"""),
        Tool("drive_read", "google", "قراءة ملف من Drive", """{"file_id":"..."}"""),
        Tool("gmail_search", "google", "بحث في Gmail", """{"query":"from:x newer_than:7d","max":10}"""),
        Tool("gmail_read", "google", "قراءة رسالة Gmail", """{"id":"..."}""")
    )

    /** يقبل أسماء بصيغ مختلفة (github.create_branch، GitHub-Create-Branch…) ويوحّدها. */
    fun normalize(name: String): String = name.trim().lowercase().replace('.', '_').replace('-', '_').replace(' ', '_')

    fun available(c: Context): List<Tool> = ALL.filter {
        when (it.group) {
            "github" -> AppSettings.isConnected(c)
            "google" -> AppSettings.isGoogleConnected(c)
            else -> true
        }
    }

    fun find(c: Context, name: String): Tool? {
        val n = normalize(name)
        return available(c).firstOrNull { it.name == n }
    }

    fun listJson(c: Context): String {
        val arr = JSONArray()
        available(c).forEach { arr.put(JSONObject().put("name", it.name).put("desc", it.desc).put("args", it.args)) }
        return arr.toString()
    }

    /** أول قيمة غير فارغة من عدة أسماء محتملة للمعامل (النماذج تختلف في التسمية). */
    private fun JSONObject.str(vararg keys: String): String {
        for (k in keys) {
            val v = opt(k)
            if (v != null && v != JSONObject.NULL && v.toString().isNotBlank()) return v.toString()
        }
        return ""
    }

    private fun JSONObject.int(default: Int, vararg keys: String): Int =
        str(*keys).toIntOrNull() ?: default

    private fun JSONObject.bool(vararg keys: String): Boolean = str(*keys).equals("true", true)

    fun summary(c: Context, t: Tool, a: JSONObject): String {
        val repo = a.str("repo").ifBlank { AppSettings.repo(c) }
        val ref = a.str("ref", "branch").ifBlank { AppSettings.branch(c) }
        return when (t.name) {
            "github_write_file" -> "كتابة ${a.str("path", "file")} (${a.str("content").length} حرف) مباشرة على GitHub\nالمستودع: $repo\nالفرع: $ref\nالرسالة: ${a.str("message")}"
            "github_create_branch" -> "إنشاء فرع ${a.str("name", "branch", "new_branch", "branch_name")} من ${a.str("from", "base", "source").ifBlank { AppSettings.branch(c) }}\nالمستودع: $repo"
            "github_create_pr" -> "فتح PR: ${a.str("title")}\n${a.str("head")} ← ${a.str("base").ifBlank { AppSettings.branch(c) }}\nالمستودع: $repo"
            "github_build" -> "تشغيل البناء ${a.str("workflow").ifBlank { "build.yml" }} على $ref\nالمستودع: $repo"
            "github_clone" -> "تنزيل $repo ($ref) إلى مجلد «${a.str("dir").ifBlank { repo.substringAfter('/') }}» في مساحة العمل\n(تُستبدل الملفات المتعارضة هناك)"
            "workspace_push" -> {
                val dir = a.str("dir", "path")
                val (files, _) = try { Workspace.collectFiles(c, dir) } catch (e: Exception) { emptyMap<String, File>() to emptyList<String>() }
                "رفع مجلد «$dir» (${files.size} ملف، يُرفع المتغير فقط)\nإلى $repo — الفرع: ${a.str("branch", "head").ifBlank { ref }} (الأساس ${a.str("base").ifBlank { AppSettings.branch(c) }})\nالرسالة: ${a.str("message")}"
            }
            "github_merge_pr" -> "دمج PR #${a.str("number", "pr")} في $repo (${a.str("method").ifBlank { "squash" }})\nلن يتم الدمج إلا إذا نجح البناء كاملاً."
            "fs_delete" -> "حذف «${a.str("path")}» من مساحة العمل المحلية"
            else -> t.name
        }
    }

    private fun ok(data: Any): JSONObject = JSONObject().put("ok", true).put("data", data)
    private fun err(msg: String): JSONObject = JSONObject().put("ok", false).put("error", msg)
    private fun cap(s: String, n: Int = 20_000) = if (s.length > n) s.take(n) + "\n…[اقتُطع]" else s

    private fun sliceLines(text: String, start: Int, end: Int, max: Int): String {
        val lines = text.lines()
        if (start <= 0 && end <= 0) return cap(text, max)
        val from = (if (start > 0) start else 1).coerceAtMost(lines.size.coerceAtLeast(1))
        val to = (if (end > 0) end else lines.size).coerceAtMost(lines.size).coerceAtLeast(from)
        return "[الأسطر $from-$to من ${lines.size}]\n" + cap(lines.subList(from - 1, to).joinToString("\n"), max)
    }

    fun execute(c: Context, rawName: String, a: JSONObject): JSONObject = try {
        val name = normalize(rawName)
        val gh = { GitHubClient(AppSettings.token(c)) }
        val repo = a.str("repo").ifBlank { AppSettings.repo(c) }
        val ref = a.str("ref", "branch").ifBlank { AppSettings.branch(c) }
        when (name) {
            "web_search" -> ok(WebTools.search(a.str("query", "q"), a.int(8, "max")).joinToString("\n\n") { "${it.title}\n${it.url}\n${it.snippet}" })
            "web_fetch" -> ok(WebTools.fetch(a.str("url", "link"), a.int(12_000, "max_chars")))

            "fs_tree" -> ok(Workspace.tree(c, a.str("path").ifBlank { "." }, a.int(3, "depth")))
            "fs_list" -> ok(Workspace.list(c, a.str("path").ifBlank { "." }))
            "fs_read" -> ok(Workspace.read(c, a.str("path", "file", "filepath"), a.int(0, "start_line", "start"), a.int(0, "end_line", "end"), a.int(16_000, "max_chars")))
            "fs_write" -> ok(Workspace.write(c, a.str("path", "file", "filepath"), a.optString("content")))
            "fs_replace" -> ok(Workspace.replace(c, a.str("path", "file", "filepath"), a.optString("old"), a.optString("new"), a.bool("all")))
            "fs_search" -> ok(Workspace.search(c, a.str("query", "q"), a.str("path").ifBlank { "." }, a.bool("regex"), a.int(50, "max")))
            "fs_delete" -> ok(Workspace.delete(c, a.str("path")))

            "github_whoami" -> ok("${gh().loginSync()} — المستودع الافتراضي: ${AppSettings.repo(c)} (فرع ${AppSettings.branch(c)})\n" +
                runCatching { gh().permissionsSync(repo) }.getOrElse { "تعذّر فحص الصلاحيات: ${it.message}" })
            "github_list_repos" -> ok(gh().reposSync().joinToString("\n") { "${it.fullName} | ${it.defaultBranch} | ${if (it.isPrivate) "خاص" else "عام"}" })
            "github_list_dir" -> ok(gh().listDirSync(repo, a.str("path"), ref).joinToString("\n") { "${it.type} | ${it.path}" })
            "github_read_file" -> ok(sliceLines(gh().readFileSync(repo, a.str("path", "file", "filepath"), ref).text, a.int(0, "start_line", "start"), a.int(0, "end_line", "end"), 16_000))
            "github_search_code" -> ok(gh().searchCodeSync(repo, a.str("query", "q")).joinToString("\n").ifBlank { "لا نتائج" })
            "github_runs" -> ok(gh().latestRunsSync(repo).joinToString("\n") { "${it.id} | ${it.status} | ${it.conclusion} | ${it.branch} | ${it.title}" })
            "github_failed_logs" -> ok(cap(gh().failedLogsSync(repo, a.str("run_id", "id")), 14_000))
            "github_clone" -> {
                val dir = a.str("dir").ifBlank { repo.substringAfter('/') }
                val zip = gh().downloadSync("/repos/$repo/zipball/${java.net.URLEncoder.encode(ref, "UTF-8").replace("%2F", "/")}", 80 * 1024 * 1024)
                val n = Workspace.importZip(c, zip, dir)
                ok("نُزّل $n ملفاً من $repo ($ref) إلى «$dir». ابدأ بـ fs_tree للاستكشاف.")
            }
            "workspace_diff", "workspace_push" -> {
                val dir = a.str("dir", "path")
                require(dir.isNotBlank()) { "dir مطلوب" }
                val branch = a.str("branch", "head", "ref").ifBlank { AppSettings.branch(c) }
                val base = a.str("base", "from").ifBlank { AppSettings.branch(c) }
                val (files, skipped) = Workspace.collectFiles(c, dir)
                val bytes = files.mapValues { it.value.readBytes() }
                val push = name == "workspace_push"
                if (push) require(branch != gh().defaultBranchSync(repo)) {
                    "ممنوع الرفع المباشر إلى الفرع الرئيسي ($branch). ارفع إلى فرع عمل جديد (مثل fix/موضوع) ثم افتح PR وادمجه بعد نجاح البناء."
                }
                val message = a.str("message").ifBlank { "Update from Chat Free" }
                val r = gh().pushFilesSync(repo, branch, base, bytes, message, dryRun = !push)
                if (push && r.changed.isNotEmpty()) lastPush[branch] = System.currentTimeMillis()
                val note = if (skipped.isEmpty()) "" else "\nتجاوزتُ: ${skipped.take(10).joinToString("، ")}"
                when {
                    r.changed.isEmpty() -> ok("لا تغييرات مقارنةً بالفرع $branch$note")
                    !push -> ok("تغييرات محلية غير مرفوعة (${r.changed.size}):\n${r.changed.take(80).joinToString("\n")}$note")
                    else -> ok("رُفع ${r.changed.size} ملف إلى $branch (commit ${r.commit?.take(7)})${if (r.newBranch) " — فرع جديد من $base" else ""}$note")
                }
            }
            "github_write_file" -> {
                val path = a.str("path", "file", "filepath")
                require(path.isNotBlank()) { "path مطلوب" }
                val client = gh()
                val sha = runCatching { client.readFileSync(repo, path, ref).sha }.getOrNull()
                val commit = client.writeFileSync(repo, path, a.optString("content"), a.str("message").ifBlank { "Update $path" }, ref, sha)
                ok("تم الحفظ — commit $commit")
            }
            "github_create_branch" -> {
                val newName = a.str("name", "branch", "new_branch", "branch_name")
                require(newName.isNotBlank()) { "name مطلوب (اسم الفرع الجديد)" }
                val from = a.str("from", "base", "source").ifBlank { AppSettings.branch(c) }
                gh().createBranchSync(repo, newName, from)
                ok("أُنشئ الفرع $newName من $from في $repo")
            }
            "github_create_pr" -> {
                val head = a.str("head", "branch")
                val res = gh().createPullRequestSync(repo, a.str("title"), head, a.str("base").ifBlank { AppSettings.branch(c) }, a.str("body", "description"))
                lastPush[head] = System.currentTimeMillis()
                ok("$res — الآن راقب البناء بـ github_wait_build على الفرع $head")
            }
            "github_wait_build" -> {
                val branch = a.str("branch", "head", "ref")
                require(branch.isNotBlank() || a.str("run_id", "id").isNotBlank()) { "branch أو run_id مطلوب" }
                ok(gh().waitBuildSync(repo, branch, a.int(540, "timeout"), a.str("run_id", "id"), lastPush[branch] ?: (System.currentTimeMillis() - 30 * 60_000L)))
            }
            "github_merge_pr" -> {
                val number = a.int(0, "number", "pr", "pr_number")
                require(number > 0) { "number مطلوب (رقم الـ PR)" }
                ok(gh().mergePullRequestSync(repo, number, a.str("method")))
            }
            "github_build" -> {
                gh().dispatchBuildSync(repo, a.str("workflow").ifBlank { "build.yml" }, ref)
                lastPush[ref] = System.currentTimeMillis()
                ok("بدأ البناء على $ref — راقبه بـ github_wait_build")
            }

            "drive_search" -> ok(GoogleClient.driveSearch(c, a.str("text", "query", "q"), a.int(10, "max")).joinToString("\n").ifBlank { "لا نتائج" })
            "drive_read" -> ok(GoogleClient.driveRead(c, a.str("file_id", "id"), a.int(12_000, "max_chars")))
            "gmail_search" -> ok(GoogleClient.gmailSearch(c, a.str("query", "q"), a.int(10, "max")).joinToString("\n").ifBlank { "لا نتائج" })
            "gmail_read" -> ok(GoogleClient.gmailRead(c, a.str("id", "message_id"), a.int(8_000, "max_chars")))
            else -> err("أداة غير معروفة: $rawName")
        }
    } catch (t: Throwable) {
        err(t.message ?: t.javaClass.simpleName)
    }
}
