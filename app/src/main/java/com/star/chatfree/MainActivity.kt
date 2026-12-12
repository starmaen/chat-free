package com.star.chatfree

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * تطبيق Chat Free: غلاف أصلي (WebView) لصفحة https://www.toolxz.com/chat
 *
 * مبادئ هذه النسخة:
 * - لا يوجد أي زر GitHub ظاهر على الواجهة الرئيسية.
 * - زر إعدادات ناعم (ترس شفاف أعلى اليمين) يفتح شاشة الإعدادات البدائية
 *   حيث يوضع رابط المستودع + التوكن ويُحفظان.
 * - الربط حقيقي: بعد كل تحميل للصفحة يُحقن ملف assets/agent.js فيتعرف الوكيل
 *   على window.ChatFreeAgent ويستطيع الاتصال بـ GitHub بالرابط والتوكن
 *   (connect) ثم العمل على المستودع (قراءة/كتابة/فروع/بناء/عمليات).
 * - التوكن يُحفظ على الجهاز فقط، ولا يُعاد إلى JavaScript ولا يُسجَّل في أي سجل.
 */
class MainActivity : Activity() {

    companion object {
        private const val START_URL = "https://www.toolxz.com/chat"
        private const val FILE_CHOOSER_REQUEST = 1001
        private const val BRIDGE_NAME = "ChatFreeAgent"
        private const val SHIM_ASSET = "agent.js"
    }

    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)
        webView = WebView(this)
        root.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // زر إعدادات ناعم (ترس شفاف) — لا شيء آخر على الواجهة الرئيسية.
        val gear = TextView(this).apply {
            text = "⚙"
            textSize = 17f
            setTextColor(0x8AFFFFFF.toInt())
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x26000000)
            }
            contentDescription = getString(R.string.settings_title)
            setOnClickListener {
                startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
            }
        }
        root.addView(
            gear,
            FrameLayout.LayoutParams(dp(34), dp(34), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(8)
                rightMargin = dp(8)
            }
        )

        setContentView(root)
        configureWebView()

        if (savedInstanceState == null) {
            webView.loadUrl(START_URL)
        } else {
            webView.restoreState(savedInstanceState)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.setSupportZoom(false)
        s.builtInZoomControls = false
        s.mediaPlaybackRequiresUserGesture = false
        s.javaScriptCanOpenWindowsAutomatically = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.userAgentString = s.userAgentString + " ChatFree/1.0"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }

        // الجسر الداخلي: الوكيل ينفّذ عمليات GitHub من داخل الصفحة.
        webView.addJavascriptInterface(AgentBridge(), BRIDGE_NAME)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = handleUrl(request.url)

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                handleUrl(Uri.parse(url))

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                // حقن شيم الوكيل بعد كل تحميل: يعرّف window.ChatFreeAgent
                // ويطلق حدث chatfree-ready.
                injectShim(view)
            }

            @SuppressLint("NewApi")
            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                super.onReceivedError(view, request, error)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request.isForMainFrame) {
                    Toast.makeText(this@MainActivity, R.string.error_network, Toast.LENGTH_SHORT)
                        .show()
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread { request.grant(request.resources) }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback
            ) {
                callback.invoke(origin, true, false)
            }

            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                return try {
                    startActivityForResult(params.createIntent(), FILE_CHOOSER_REQUEST)
                    true
                } catch (e: Exception) {
                    filePathCallback = null
                    false
                }
            }
        }

        webView.setDownloadListener { url, _, _, _, _ ->
            openExternal(Uri.parse(url))
        }
    }

    /** يحقن assets/agent.js في الصفحة الحالية (شيم الوكيل). */
    private fun injectShim(view: WebView) {
        val js = try {
            assets.open(SHIM_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (t: Throwable) {
            return
        }
        if (js.isBlank()) return
        view.evaluateJavascript(js, null)
    }

    // ---------- الجسر الداخلي بين الصفحة وGitHub ----------

    /**
     * كل دالة تعيد JSON نصياً: {"ok":true,...} أو {"ok":false,"error":"..."}.
     * التوكن يُقرأ من التخزين المحلي داخل الجهاز ولا يُعاد إلى الصفحة أبداً.
     */
    private inner class AgentBridge {

        private fun client(): GitHubClient? {
            val token = AppSettings.token(this@MainActivity)
            return if (token.isBlank()) null else GitHubClient(token)
        }

        private fun fail(message: String): String =
            JSONObject().put("ok", false).put("error", message).toString()

        private fun ok(build: JSONObject.() -> Unit): String =
            JSONObject().put("ok", true).apply(build).toString()

        private fun <T> run(block: (GitHubClient) -> T): String {
            val c = client() ?: return fail(getString(R.string.bridge_no_token))
            return try {
                val value = block(c)
                val out = JSONObject().put("ok", true)
                when (value) {
                    is String -> out.put("data", value)
                    is List<*> -> out.put("data", JSONArray(value))
                    else -> out.put("data", value.toString())
                }
                out.toString()
            } catch (t: Throwable) {
                fail(t.message ?: t.javaClass.simpleName)
            }
        }

        /** حالة الربط: { ok, connected, repo, branch, login }. */
        @JavascriptInterface
        fun status(): String = ok {
            put("connected", AppSettings.isConnected(this@MainActivity))
            put("repo", AppSettings.repo(this@MainActivity))
            put("branch", AppSettings.branch(this@MainActivity))
            put("login", AppSettings.login(this@MainActivity))
        }

        /**
         * الربط الحقيقي: يتحقق من التوكن عبر GET /user ثم يحفظ
         * (التوكن + اسم المستخدم + المستودع) على الجهاز.
         * repo يقبل "owner/repo" أو "https://github.com/owner/repo".
         */
        @JavascriptInterface
        fun connect(repo: String, token: String): String {
            val cleanToken = token.trim()
            if (cleanToken.isBlank()) return fail(getString(R.string.bridge_no_token))
            val cleanRepo = normalizeRepo(repo)
            if (cleanRepo.isBlank()) return fail(getString(R.string.bridge_bad_repo))
            return try {
                val login = GitHubClient(cleanToken).loginSync()
                if (login.isBlank()) return fail(getString(R.string.bridge_bad_token))
                AppSettings.setToken(this@MainActivity, cleanToken)
                AppSettings.setLogin(this@MainActivity, login)
                AppSettings.setRepo(this@MainActivity, cleanRepo)
                ok {
                    put("connected", true)
                    put("login", login)
                    put("repo", cleanRepo)
                    put("branch", AppSettings.branch(this@MainActivity))
                }
            } catch (t: Throwable) {
                fail(t.message ?: t.javaClass.simpleName)
            }
        }

        /** قطع الربط: يمسح التوكن واسم المستخدم المتحقق. */
        @JavascriptInterface
        fun disconnect(): String {
            AppSettings.clear(this@MainActivity)
            return ok { put("connected", false) }
        }

        @JavascriptInterface
        fun repo(): String = AppSettings.repo(this@MainActivity)

        @JavascriptInterface
        fun branch(): String = AppSettings.branch(this@MainActivity)

        @JavascriptInterface
        fun whoami(): String = run { it.loginSync() }

        @JavascriptInterface
        fun listRepos(): String = run { c ->
            c.reposSync().map { "${it.fullName}|${it.defaultBranch}|${it.isPrivate}" }
        }

        @JavascriptInterface
        fun listDir(path: String, ref: String): String = run { c ->
            c.listDirSync(AppSettings.repo(this@MainActivity), path, refOr(ref))
                .map { "${it.type}|${it.path}" }
        }

        @JavascriptInterface
        fun readFile(path: String, ref: String): String = run { c ->
            c.readFileSync(AppSettings.repo(this@MainActivity), path, refOr(ref)).text
        }

        @JavascriptInterface
        fun writeFile(path: String, content: String, message: String, ref: String): String =
            run { c ->
                val repo = AppSettings.repo(this@MainActivity)
                val target = refOr(ref)
                val sha = try {
                    c.readFileSync(repo, path, target).sha
                } catch (t: Throwable) {
                    null
                }
                c.writeFileSync(repo, path, content, message, target, sha)
            }

        @JavascriptInterface
        fun createBranch(name: String, from: String): String = run { c ->
            c.createBranchSync(AppSettings.repo(this@MainActivity), name, refOr(from))
            name
        }

        @JavascriptInterface
        fun buildNow(ref: String): String = run { c ->
            c.dispatchBuildSync(AppSettings.repo(this@MainActivity), "build.yml", refOr(ref))
            refOr(ref)
        }

        @JavascriptInterface
        fun runs(): String = run { c ->
            c.latestRunsSync(AppSettings.repo(this@MainActivity))
                .map { "${it.id}|${it.status}|${it.conclusion}|${it.branch}|${it.title}" }
        }

        private fun refOr(ref: String): String =
            if (ref.isBlank()) AppSettings.branch(this@MainActivity) else ref
    }

    // ---------- التنقل والملفات ----------

    private fun handleUrl(uri: Uri): Boolean {
        val host = uri.host?.lowercase() ?: return false
        val internal = host == "toolxz.com" || host.endsWith(".toolxz.com")
        if (internal) return false
        if (uri.scheme == "http" || uri.scheme == "https") {
            openExternal(uri)
            return true
        }
        return false
    }

    private fun openExternal(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in the Android SDK but still the only callback on API 21+")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == FILE_CHOOSER_REQUEST) {
            val callback = filePathCallback
            filePathCallback = null
            if (callback != null) {
                var results: Array<Uri>? = null
                if (resultCode == RESULT_OK && data != null) {
                    val clip = data.clipData
                    results = if (clip != null) {
                        Array(clip.itemCount) { clip.getItemAt(it).uri }
                    } else {
                        data.data?.let { arrayOf(it) }
                    }
                }
                callback.onReceiveValue(results)
            }
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && webView.canGoBack()) {
            webView.goBack()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}

/**
 * يطبّع رابط المستودع إلى "owner/repo":
 * "https://github.com/owner/repo.git" → "owner/repo".
 * يعيد نصاً فارغاً إذا لم يكن صالحاً.
 */
private fun normalizeRepo(input: String): String {
    var v = input.trim()
    if (v.isEmpty()) return ""
    v = v.removePrefix("https://").removePrefix("http://")
    v = v.removePrefix("www.")
    if (v.startsWith("github.com/")) v = v.removePrefix("github.com/")
    v = v.trim('/')
    if (v.endsWith(".git")) v = v.dropLast(4)
    val parts = v.split('/').filter { it.isNotBlank() }
    return if (parts.size >= 2) "${parts[0]}/${parts[1]}" else ""
}
