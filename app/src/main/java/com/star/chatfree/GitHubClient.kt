package com.star.chatfree

import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * عميل GitHub REST بسيط بلا أي اعتمادية خارجية:
 * HttpURLConnection للشبكة + org.json (مدمج في أندرويد) للتحليل.
 *
 * نسختان من كل عملية:
 * - `*Sync` متزامنة: يستخدمها الجسر الداخلي (window.ChatFreeAgent) لأن
 *   @JavascriptInterface تُنفَّذ على خيط JavaBinder ويجب أن تعيد القيمة فوراً.
 * - غير المتزامنة (login/repos/...): تستخدمها شاشة الإعدادات لاختبار الاتصال
 *   دون تجميد الواجهة، وتعيد النتيجة على الخيط الرئيسي.
 *
 * التوكن يُمرَّر في الترويسة Authorization فقط، ولا يُخزَّن هنا ولا يُعاد إلى الصفحة.
 */
class GitHubClient(private val token: String) {

    data class Repo(val fullName: String, val defaultBranch: String, val isPrivate: Boolean)
    data class Entry(val name: String, val path: String, val type: String, val sha: String)
    data class FileData(val path: String, val sha: String, val text: String)
    data class Run(val id: Long, val title: String, val status: String, val conclusion: String, val branch: String)

    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    private fun <T> async(work: () -> T, done: (Result<T>) -> Unit) {
        pool.execute {
            val result = try {
                Result.success(work())
            } catch (t: Throwable) {
                Result.failure(t)
            }
            main.post { done(result) }
        }
    }

    // ---------- الشبكة ----------

    private fun call(method: String, path: String, body: String?): String {
        val conn = URL("https://api.github.com$path").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15000
            conn.readTimeout = 25000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            conn.setRequestProperty("User-Agent", "ChatFree-Android")
            if (token.isNotBlank()) {
                conn.setRequestProperty("Authorization", "Bearer $token")
            }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let { s ->
                BufferedReader(InputStreamReader(s, Charsets.UTF_8)).use { it.readText() }
            }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("GitHub $code: ${text.take(300)}")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    /** ترميز مقاطع المسار مع إبقاء الشرطة المائلة (أسماء الفروع مثل feature/x). */
    private fun encPath(value: String): String = value.split('/').joinToString("/") { enc(it).replace("+", "%20") }

    private fun contentsPath(repo: String, path: String, ref: String): String {
        val clean = path.trim('/')
        val suffix = if (clean.isEmpty()) "" else "/$clean"
        return "/repos/$repo/contents$suffix?ref=${enc(ref)}"
    }

    // ---------- عمليات متزامنة (للجسر الداخلي) ----------

    /** اسم المستخدم المالك للتوكن. */
    fun loginSync(): String =
        JSONObject(call("GET", "/user", null)).optString("login")

    /** مستودعات الحساب (الأحدث تحديثاً أولاً). */
    fun reposSync(): List<Repo> {
        val arr = JSONArray(call("GET", "/user/repos?per_page=100&sort=updated", null))
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Repo(
                o.optString("full_name"),
                o.optString("default_branch", "main"),
                o.optBoolean("private")
            )
        }
    }

    /** محتويات مجلد: مجلدات أولاً ثم ملفات أبجدياً. */
    fun listDirSync(repo: String, path: String, ref: String): List<Entry> {
        val arr = JSONArray(call("GET", contentsPath(repo, path, ref), null))
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Entry(
                o.optString("name"),
                o.optString("path"),
                o.optString("type"),
                o.optString("sha")
            )
        }.sortedWith(compareBy({ it.type != "dir" }, { it.name.lowercase() }))
    }

    /** قراءة ملف نصي (base64 → UTF-8). */
    fun readFileSync(repo: String, path: String, ref: String): FileData {
        val o = JSONObject(call("GET", contentsPath(repo, path, ref), null))
        if (o.optString("encoding") == "none" || o.optString("content").isEmpty()) {
            throw IllegalStateException("الملف كبير جداً أو غير نصي (لا يمكن قراءته عبر API)")
        }
        val raw = o.optString("content").replace("\n", "")
        val text = String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8)
        return FileData(o.optString("path"), o.optString("sha"), text)
    }

    /** إنشاء/تحديث ملف = commit على الفرع المحدد. */
    fun writeFileSync(
        repo: String,
        path: String,
        text: String,
        message: String,
        branch: String,
        sha: String?
    ): String {
        val body = JSONObject().apply {
            put("message", message)
            put("content", Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
            put("branch", branch)
            if (!sha.isNullOrBlank()) put("sha", sha)
        }
        val o = JSONObject(call("PUT", "/repos/$repo/contents/${path.trim('/')}", body.toString()))
        return o.optJSONObject("commit")?.optString("sha").orEmpty()
    }

    /** إنشاء فرع جديد من فرع قائم. */
    fun createBranchSync(repo: String, branch: String, from: String) {
        val refJson = JSONObject(call("GET", "/repos/$repo/git/ref/heads/${encPath(from)}", null))
        val sha = refJson.getJSONObject("object").getString("sha")
        val body = JSONObject().apply {
            put("ref", "refs/heads/$branch")
            put("sha", sha)
        }
        call("POST", "/repos/$repo/git/refs", body.toString())
    }

    /** تشغيل بناء GitHub Actions يدوياً (workflow_dispatch). */
    fun dispatchBuildSync(repo: String, workflowFile: String, ref: String) {
        val body = JSONObject().apply { put("ref", ref) }
        call("POST", "/repos/$repo/actions/workflows/${enc(workflowFile)}/dispatches", body.toString())
    }

    /** آخر عمليات البناء. */
    fun latestRunsSync(repo: String): List<Run> {
        val arr = JSONObject(call("GET", "/repos/$repo/actions/runs?per_page=10", null))
            .getJSONArray("workflow_runs")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Run(
                o.optLong("id"),
                o.optString("display_title", o.optString("name")),
                o.optString("status"),
                o.optString("conclusion", ""),
                o.optString("head_branch")
            )
        }
    }

    /** بحث في كود مستودع واحد. */
    fun searchCodeSync(repo: String, query: String): List<String> {
        val q = enc("$query repo:$repo")
        val arr = JSONObject(call("GET", "/search/code?q=$q&per_page=10", null)).getJSONArray("items")
        return (0 until arr.length()).map { arr.getJSONObject(it).optString("path") }
    }

    /** فتح طلب دمج (Pull Request). */
    fun createPullRequestSync(repo: String, title: String, head: String, base: String, body: String): String {
        val payload = JSONObject().apply {
            put("title", title); put("head", head); put("base", base); put("body", body)
        }
        val pr = JSONObject(call("POST", "/repos/$repo/pulls", payload.toString()))
        return "PR #${pr.optInt("number")} ${pr.optString("html_url")}"
    }

    fun defaultBranchSync(repo: String): String =
        JSONObject(call("GET", "/repos/$repo", null)).optString("default_branch", "main")

    private fun parseIsoMs(iso: String): Long = try {
        val f = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
        f.timeZone = java.util.TimeZone.getTimeZone("UTC")
        f.parse(iso)?.time ?: 0L
    } catch (t: Throwable) { 0L }

    /**
     * ينتظر انتهاء بناء الفرع (أو التشغيلة [runIdArg]) ويعيد النجاح أو سبب الفشل مع أسطر الأخطاء.
     * يتجاهل التشغيلات الأقدم من [sinceMs] كي لا يخلط بين نتيجة قديمة وآخر رفع.
     */
    fun waitBuildSync(repo: String, branch: String, timeoutSec: Int, runIdArg: String, sinceMs: Long): String {
        val started = System.currentTimeMillis()
        val deadline = started + timeoutSec.coerceIn(30, 540) * 1000L
        var runId = runIdArg
        while (System.currentTimeMillis() < deadline) {
            val run: JSONObject? = if (runId.isNotBlank()) {
                JSONObject(call("GET", "/repos/$repo/actions/runs/$runId", null))
            } else {
                val arr = JSONObject(call("GET", "/repos/$repo/actions/runs?branch=${encPath(branch)}&per_page=5", null)).getJSONArray("workflow_runs")
                (0 until arr.length()).map { arr.getJSONObject(it) }.firstOrNull { parseIsoMs(it.optString("created_at")) >= sinceMs - 5000 }
            }
            if (run == null) {
                if (System.currentTimeMillis() - started > 90_000)
                    return "لم يبدأ أي بناء للفرع $branch خلال 90 ثانية من الانتظار. افتح PR أو شغّل github_build ثم أعد المراقبة."
                Thread.sleep(8000)
                continue
            }
            runId = run.optLong("id").toString()
            if (run.optString("status") == "completed") {
                val conclusion = run.optString("conclusion")
                return if (conclusion == "success") "نجح البناء ✓ (تشغيلة $runId) ${run.optString("html_url")}"
                else "فشل البناء (النتيجة: $conclusion، تشغيلة $runId). التفاصيل:\n" + failedLogsSync(repo, runId)
            }
            Thread.sleep(15_000)
        }
        return "انتهت مهلة الانتظار والبناء ما زال يعمل (تشغيلة $runId). استدعِ github_wait_build مجدداً مع run_id=$runId"
    }

    /** دمج PR **فقط** بعد اكتمال كل فحوص البناء بنجاح وخلوّه من التعارض. */
    fun mergePullRequestSync(repo: String, number: Int, method: String): String {
        val pr = JSONObject(call("GET", "/repos/$repo/pulls/$number", null))
        require(pr.optString("state") == "open") { "الـ PR #$number ليس مفتوحاً" }
        val sha = pr.getJSONObject("head").getString("sha")
        val checks = JSONObject(call("GET", "/repos/$repo/commits/$sha/check-runs?per_page=50", null)).getJSONArray("check_runs")
        if (checks.length() == 0) throw IllegalStateException("لا توجد فحوص بناء على آخر commit — شغّل البناء وراقبه بـ github_wait_build أولاً")
        for (i in 0 until checks.length()) {
            val ck = checks.getJSONObject(i)
            if (ck.optString("status") != "completed") throw IllegalStateException("الفحص «${ck.optString("name")}» لم يكتمل بعد — انتظر بـ github_wait_build")
            if (ck.optString("conclusion") !in setOf("success", "skipped", "neutral"))
                throw IllegalStateException("الفحص «${ck.optString("name")}» فشل (${ck.optString("conclusion")}) — أصلحه قبل الدمج")
        }
        if (pr.has("mergeable") && !pr.isNull("mergeable") && !pr.optBoolean("mergeable"))
            throw IllegalStateException("تعارض في الدمج — حدّث الفرع من الرئيسي وأصلح التعارض")
        val m = if (method in setOf("merge", "squash", "rebase")) method else "squash"
        val res = JSONObject(call("PUT", "/repos/$repo/pulls/$number/merge", JSONObject().put("merge_method", m).toString()))
        return if (res.optBoolean("merged")) "تم دمج PR #$number ($m) ✓" else "لم يُدمج: ${res.optString("message")}"
    }
        return JSONObject(call("POST", "/repos/$repo/pulls", payload.toString())).optString("html_url")
    }

    /** وصف صلاحيات التوكن على المستودع (سبب شائع لفشل إنشاء الفروع والرفع). */
    fun permissionsSync(repo: String): String {
        val o = JSONObject(call("GET", "/repos/$repo", null))
        val p = o.optJSONObject("permissions")
        val push = p?.optBoolean("push") ?: false
        return "الكتابة على $repo: ${if (push) "مسموحة" else "غير مسموحة — التوكن لا يملك صلاحية Contents: write (أنشئ توكناً بصلاحية repo أو Contents/Pull requests read-write لهذا المستودع)"}"
    }

    // ---------- تنزيل وسجلات ----------

    /** تنزيل ثنائي: الطلب الأول بالتوكن ثم تُتبع التحويلة يدوياً **بلا** ترويسة التوكن (لا نرسله لنطاق التخزين). */
    fun downloadSync(path: String, maxBytes: Int): ByteArray {
        var url = "https://api.github.com$path"
        var withAuth = true
        repeat(5) {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 20000
                conn.readTimeout = 60000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("User-Agent", "ChatFree-Android")
                if (withAuth && token.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $token")
                val code = conn.responseCode
                if (code in 300..399) {
                    url = conn.getHeaderField("Location") ?: throw IllegalStateException("تحويلة بلا عنوان")
                    withAuth = false
                    return@repeat
                }
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.readText().orEmpty()
                    throw IllegalStateException("GitHub $code: ${err.take(200)}")
                }
                val out = java.io.ByteArrayOutputStream()
                conn.inputStream.use { s ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = s.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        if (out.size() > maxBytes) throw IllegalStateException("الملف أكبر من الحد المسموح")
                    }
                }
                return out.toByteArray()
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException("تحويلات كثيرة")
    }

    /** سبب فشل البناء: الخطوات الفاشلة + أسطر الأخطاء من سجل المهمة الفاشلة (الأحدث إن لم يُحدَّد رقم). */
    fun failedLogsSync(repo: String, runIdArg: String): String {
        val runId = runIdArg.ifBlank {
            val runs = JSONObject(call("GET", "/repos/$repo/actions/runs?status=failure&per_page=1", null)).getJSONArray("workflow_runs")
            if (runs.length() == 0) return "لا توجد عمليات بناء فاشلة"
            runs.getJSONObject(0).optLong("id").toString()
        }
        val jobs = JSONObject(call("GET", "/repos/$repo/actions/runs/$runId/jobs?per_page=20", null)).getJSONArray("jobs")
        val sb = StringBuilder("تشغيلة $runId\n")
        var shown = 0
        for (i in 0 until jobs.length()) {
            val j = jobs.getJSONObject(i)
            if (j.optString("conclusion") != "failure" || shown >= 2) continue
            shown++
            sb.append("\nالمهمة: ${j.optString("name")}\n")
            val steps = j.optJSONArray("steps")
            if (steps != null) for (k in 0 until steps.length()) {
                val st = steps.getJSONObject(k)
                if (st.optString("conclusion") == "failure") sb.append("الخطوة الفاشلة: ${st.optString("name")}\n")
            }
            val log = try {
                String(downloadSync("/repos/$repo/actions/jobs/${j.optLong("id")}/logs", 4_000_000), Charsets.UTF_8)
            } catch (t: Throwable) { "تعذّر تنزيل السجل: ${t.message}" }
            val lines = log.lines().map { it.replace(Regex("^\\d{4}-\\d\\d-\\d\\dT[\\d:.]+Z\\s?"), "") }
            val errs = lines.filter { Regex("(?i)\\berror\\b|^e: |FAILED|Exception|\\* What went wrong|Could not|cannot find|unresolved").containsMatchIn(it) }
            sb.append("أسطر الأخطاء:\n").append(errs.takeLast(60).joinToString("\n") { it.take(300) }.ifBlank { "(لم أجد أسطر أخطاء واضحة)" })
            sb.append("\n\nآخر السجل:\n").append(lines.takeLast(25).joinToString("\n") { it.take(300) })
        }
        if (shown == 0) sb.append("لا مهام فاشلة في هذه التشغيلة")
        return sb.toString()
    }

    // ---------- رفع عدة ملفات بـ commit واحد (Git Data API) ----------

    data class PushResult(val changed: List<String>, val commit: String?, val newBranch: Boolean)

    private fun gitBlobSha(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-1")
        md.update("blob ${bytes.size}\u0000".toByteArray(Charsets.US_ASCII))
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private fun refHead(repo: String, branch: String): Pair<String, String>? {
        val ref = try {
            JSONObject(call("GET", "/repos/$repo/git/ref/heads/${encPath(branch)}", null))
        } catch (e: IllegalStateException) {
            if (e.message.orEmpty().startsWith("GitHub 404")) return null else throw e
        }
        val commit = ref.getJSONObject("object").getString("sha")
        val tree = JSONObject(call("GET", "/repos/$repo/git/commits/$commit", null)).getJSONObject("tree").getString("sha")
        return commit to tree
    }

    /**
     * يقارن ملفات محلية بشجرة الفرع ويرفع المتغير/الجديد فقط في commit واحد.
     * إن لم يوجد [branch] يُنشأ من [base]. [dryRun] يعيد الفروقات دون رفع.
     */
    fun pushFilesSync(repo: String, branch: String, base: String, files: Map<String, ByteArray>, message: String, dryRun: Boolean): PushResult {
        val existing = refHead(repo, branch)
        val head = existing ?: refHead(repo, base) ?: throw IllegalStateException("الفرع الأساسي $base غير موجود")
        val tree = JSONObject(call("GET", "/repos/$repo/git/trees/${head.second}?recursive=1", null))
        val remote = HashMap<String, Pair<String, String>>()
        if (!tree.optBoolean("truncated")) {
            val arr = tree.getJSONArray("tree")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optString("type") == "blob") remote[o.getString("path")] = o.getString("sha") to o.optString("mode", "100644")
            }
        }
        val changed = files.filter { (path, bytes) -> remote[path]?.first != gitBlobSha(bytes) }.keys.toList()
        if (changed.isEmpty() || dryRun) return PushResult(changed, null, existing == null)
        require(changed.size <= 150) { "عدد الملفات المتغيرة ${changed.size} كبير؛ ارفع على دفعات (مجلدات فرعية)" }
        val entries = JSONArray()
        for (path in changed) {
            val blob = JSONObject(call("POST", "/repos/$repo/git/blobs", JSONObject()
                .put("content", Base64.encodeToString(files.getValue(path), Base64.NO_WRAP)).put("encoding", "base64").toString()))
            entries.put(JSONObject().put("path", path).put("mode", remote[path]?.second ?: "100644").put("type", "blob").put("sha", blob.getString("sha")))
        }
        val newTree = JSONObject(call("POST", "/repos/$repo/git/trees", JSONObject().put("base_tree", head.second).put("tree", entries).toString()))
        val commit = JSONObject(call("POST", "/repos/$repo/git/commits", JSONObject()
            .put("message", message).put("tree", newTree.getString("sha")).put("parents", JSONArray().put(head.first)).toString()))
        val sha = commit.getString("sha")
        if (existing == null) call("POST", "/repos/$repo/git/refs", JSONObject().put("ref", "refs/heads/$branch").put("sha", sha).toString())
        else call("PATCH", "/repos/$repo/git/refs/heads/${encPath(branch)}", JSONObject().put("sha", sha).toString())
        return PushResult(changed, sha, existing == null)
    }

    // ---------- عمليات غير متزامنة (لواجهة الإعدادات) ----------

    /** اختبار الاتصال: GET /user ثم إرجاع اسم المستخدم. */
    fun login(done: (Result<String>) -> Unit) = async({ loginSync() }, done)

    /** فروع المستودع. */
    fun branches(repo: String, done: (Result<List<String>>) -> Unit) = async({
        val arr = JSONArray(call("GET", "/repos/$repo/branches?per_page=100", null))
        (0 until arr.length()).map { arr.getJSONObject(it).optString("name") }
    }, done)
}
