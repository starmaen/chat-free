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
import java.util.concurrent.Executors

/**
 * عميل GitHub REST بسيط بلا أي اعتمادية خارجية:
 * HttpURLConnection للشبكة + org.json (مدمج في أندرويد) للتحليل.
 *
 * كل الدوال غير متزامنة وتعيد النتيجة على الخيط الرئيسي،
 * والتوكن يُمرَّر في الترويسة Authorization ولا يُخزَّن هنا.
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

    private fun contentsPath(repo: String, path: String, ref: String): String {
        val clean = path.trim('/')
        val suffix = if (clean.isEmpty()) "" else "/$clean"
        return "/repos/$repo/contents$suffix?ref=${enc(ref)}"
    }

    /** اسم المستخدم المالك للتوكن. */
    fun login(done: (Result<String>) -> Unit) = async({
        JSONObject(call("GET", "/user", null)).optString("login")
    }, done)

    /** مستودعات الحساب (الأحدث تحديثاً أولاً). */
    fun repos(done: (Result<List<Repo>>) -> Unit) = async({
        val arr = JSONArray(call("GET", "/user/repos?per_page=100&sort=updated", null))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Repo(
                o.optString("full_name"),
                o.optString("default_branch", "main"),
                o.optBoolean("private")
            )
        }
    }, done)

    /** محتويات مجلد: مجلدات أولاً ثم ملفات أبجدياً. */
    fun listDir(repo: String, path: String, ref: String, done: (Result<List<Entry>>) -> Unit) = async({
        val arr = JSONArray(call("GET", contentsPath(repo, path, ref), null))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Entry(
                o.optString("name"),
                o.optString("path"),
                o.optString("type"),
                o.optString("sha")
            )
        }.sortedWith(compareBy({ it.type != "dir" }, { it.name.lowercase() }))
    }, done)

    /** قراءة ملف نصي (base64 → UTF-8). */
    fun readFile(repo: String, path: String, ref: String, done: (Result<FileData>) -> Unit) = async({
        val o = JSONObject(call("GET", contentsPath(repo, path, ref), null))
        if (o.optString("encoding") == "none" || o.optString("content").isEmpty()) {
            throw IllegalStateException("الملف كبير جداً أو غير نصي (لا يمكن قراءته عبر API)")
        }
        val raw = o.optString("content").replace("\n", "")
        val text = String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8)
        FileData(o.optString("path"), o.optString("sha"), text)
    }, done)

    /** إنشاء/تحديث ملف = commit على الفرع المحدد. */
    fun writeFile(
        repo: String,
        path: String,
        text: String,
        message: String,
        branch: String,
        sha: String?,
        done: (Result<String>) -> Unit
    ) = async({
        val body = JSONObject().apply {
            put("message", message)
            put("content", Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
            put("branch", branch)
            if (!sha.isNullOrBlank()) put("sha", sha)
        }
        val o = JSONObject(call("PUT", "/repos/$repo/contents/${path.trim('/')}", body.toString()))
        o.optJSONObject("commit")?.optString("sha").orEmpty()
    }, done)

    /** فروع المستودع. */
    fun branches(repo: String, done: (Result<List<String>>) -> Unit) = async({
        val arr = JSONArray(call("GET", "/repos/$repo/branches?per_page=100", null))
        (0 until arr.length()).map { arr.getJSONObject(it).optString("name") }
    }, done)

    /** إنشاء فرع جديد من فرع قائم. */
    fun createBranch(repo: String, branch: String, from: String, done: (Result<Unit>) -> Unit) = async({
        val refJson = JSONObject(call("GET", "/repos/$repo/git/ref/heads/${enc(from)}", null))
        val sha = refJson.getJSONObject("object").getString("sha")
        val body = JSONObject().apply {
            put("ref", "refs/heads/$branch")
            put("sha", sha)
        }
        call("POST", "/repos/$repo/git/refs", body.toString())
        Unit
    }, done)

    /** تشغيل بناء GitHub Actions يدوياً (workflow_dispatch). */
    fun dispatchBuild(repo: String, workflowFile: String, ref: String, done: (Result<Unit>) -> Unit) = async({
        val body = JSONObject().apply { put("ref", ref) }
        call("POST", "/repos/$repo/actions/workflows/${enc(workflowFile)}/dispatches", body.toString())
        Unit
    }, done)

    /** آخر عمليات البناء. */
    fun latestRuns(repo: String, done: (Result<List<Run>>) -> Unit) = async({
        val arr = JSONObject(call("GET", "/repos/$repo/actions/runs?per_page=10", null))
            .getJSONArray("workflow_runs")
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Run(
                o.optLong("id"),
                o.optString("display_title", o.optString("name")),
                o.optString("status"),
                o.optString("conclusion", ""),
                                o.optString("head_branch")
            )
        }
    }, done)

    /**
     * تنزيل المستودع كأرشيف ZIP (clone مبسّط) إلى مجلد داخل التطبيق.
     * يستخدم codeload.github.com ولا يحتاج git.
     */
    fun downloadArchive(
        repo: String,
        ref: String,
        targetDir: java.io.File,
        done: (Result<java.io.File>) -> Unit
    ) = async({
        val safeRef = ref.replace("/", "_")
        val out = java.io.File(targetDir, "${repo.replace('/', '_')}-$safeRef.zip")
        val conn = URL("https://codeload.github.com/$repo/zip/refs/heads/$ref")
            .openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15000
            conn.readTimeout = 60000
            conn.setRequestProperty("User-Agent", "ChatFree-Android")
            if (token.isNotBlank()) {
                conn.setRequestProperty("Authorization", "Bearer $token")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("GitHub $code أثناء تنزيل الأرشيف")
            }
            targetDir.mkdirs()
            conn.inputStream.use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            }
            out
        } finally {
            conn.disconnect()
        }
    }, done)
}
