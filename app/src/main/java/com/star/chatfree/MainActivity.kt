package com.star.chatfree

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.app.DownloadManager
import android.os.Environment
import android.view.MotionEvent
import android.webkit.CookieManager
import android.webkit.URLUtil
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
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
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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
        private const val START_URL = BuildConfig.START_URL
        private const val PREFS_APP = "chatfree_app"
        private const val KEY_LAST_URL = "last_url"
        private const val KEY_LAST_VERSION = "last_version"
        /** نطاقات الموقع نفسه + نطاقات تسجيل الدخول (Google/GitHub) كي لا يُطرد المستخدم إلى المتصفح أثناء الدخول. */
        private val SITE_HOSTS = BuildConfig.HOSTS.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        private val AUTH_HOSTS = listOf("accounts.google.com", "accounts.youtube.com", "github.com", "appleid.apple.com", "login.microsoftonline.com")
        private const val FILE_CHOOSER_REQUEST = 1001
        private const val BRIDGE_NAME = "ChatFreeNative"
        private const val SHIM_ASSET = "agent.js"
    }

    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    /** رمز سري لهذه الجلسة: يُحقن في الصفحة الرئيسية فقط، فلا تستطيع الإطارات الخارجية (إعلانات...) استدعاء الجسر. */
    private val nonce: String = UUID.randomUUID().toString()
    private val worker = Executors.newCachedThreadPool()
    private val toolLog = ArrayDeque<String>()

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

        // زر ظاهر وواضح للأدوات والإعدادات (كان ترساً شبه شفاف لا يراه أحد).
        val pill = TextView(this).apply {
            text = if (BuildConfig.TOOLS) "⚙ الأدوات" else "⋮"
            textSize = if (BuildConfig.TOOLS) 13f else 18f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            minWidth = dp(36)
            minHeight = dp(36)
            alpha = 0.85f
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(0xE6161B2E.toInt())
                setStroke(dp(1), 0xFF3A4260.toInt())
            }
            // قابل للسحب كي لا يغطي أزرار الموقع؛ ضغطة قصيرة تفتح القائمة.
            var downX = 0f; var downY = 0f; var startTx = 0f; var startTy = 0f; var moved = false
            setOnTouchListener { v, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startTx = v.translationX; startTy = v.translationY; moved = false; true }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - downX; val dy = e.rawY - downY
                        if (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) moved = true
                        if (moved) { v.translationX = startTx + dx; v.translationY = startTy + dy }
                        true
                    }
                    MotionEvent.ACTION_UP -> { if (!moved) showMenu(); true }
                    else -> false
                }
            }
        }
        root.addView(
            pill,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(8)
                rightMargin = dp(8)
            }
        )

        setContentView(root)
        configureWebView()

        if (savedInstanceState == null) {
            clearCacheOnUpdate()
            webView.loadUrl(initialUrl(intent))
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
        // Google يرفض الدخول داخل WebView المعلَّم (wv / Version/4.0)؛ نجعل الوكيل كمتصفح Chrome عادي.
        s.userAgentString = s.userAgentString.replace("; wv", "").replace("Version/4.0 ", "") +
            if (BuildConfig.TOOLS) " ChatFree/1.0" else ""
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, emptySet())
            }
        } catch (t: Throwable) { }
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(webView, true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }

        // الجسر الداخلي: الوكيل ينفّذ عمليات GitHub من داخل الصفحة.
        if (BuildConfig.TOOLS) webView.addJavascriptInterface(AgentBridge(), BRIDGE_NAME)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = if (!request.isForMainFrame) false else handleUrl(request.url)

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                handleUrl(Uri.parse(url))

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                // حقن شيم الوكيل بعد كل تحميل: يعرّف window.ChatFreeAgent
                // ويطلق حدث chatfree-ready.
                CookieManager.getInstance().flush()
                if (BuildConfig.TOOLS) injectShim(view)
            }

            @SuppressLint("NewApi")
            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                super.onReceivedError(view, request, error)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request.isForMainFrame) {
                    showOfflinePage(view, request.url.toString())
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

        webView.setDownloadListener { url, userAgent, contentDisposition, mime, _ -> download(url, userAgent, contentDisposition, mime) }
    }

    /** يحقن assets/agent.js في الصفحة الحالية (شيم الوكيل). */
    private fun injectShim(view: WebView) {
        val js = try {
            assets.open(SHIM_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (t: Throwable) {
            return
        }
        if (js.isBlank()) return
        view.evaluateJavascript("window.__CF_NONCE__='" + nonce + "';" + js, null)
    }

    // ---------- الجسر الداخلي بين الصفحة والأدوات ----------

    /**
     * يُنفَّذ كل نداء بشكل غير متزامن ويُسلَّم الجواب إلى window.__cfResult.
     * التوكنات لا تغادر الطبقة الأصلية أبداً، وكل دالة تتحقق من الرمز السري nonce.
     */
    private inner class AgentBridge {

        @JavascriptInterface
        fun tools(n: String): String = if (n == nonce) ToolRegistry.listJson(this@MainActivity) else "[]"

        @JavascriptInterface
        fun status(n: String): String {
            if (n != nonce) return "{}"
            return JSONObject().put("ok", true)
                .put("github", AppSettings.isConnected(this@MainActivity))
                .put("google", AppSettings.isGoogleConnected(this@MainActivity))
                .put("repo", AppSettings.repo(this@MainActivity))
                .toString()
        }

        @JavascriptInterface
        fun notify(n: String, kind: String, text: String) {
            if (n != nonce) return
            addLog("$kind: $text")
            if (kind == "error" || kind == "info") runOnUiThread { Toast.makeText(this@MainActivity, text, Toast.LENGTH_LONG).show() }
        }

        /** قواعد عمل إضافية كتبها المستخدم في الإعدادات (تُلحق بتعليمات الذكاء). */
        @JavascriptInterface
        fun rules(n: String): String = if (n == nonce) AppSettings.customRules(this@MainActivity) else ""

        /** هل يرسل التطبيق تعليمات الأدوات تلقائياً في بداية كل محادثة؟ */
        @JavascriptInterface
        fun autoIntro(n: String): Boolean = n == nonce && autoIntroEnabled()

        @JavascriptInterface
        fun copy(n: String, text: String) {
            if (n != nonce) return
            runOnUiThread {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("ChatFree", text))
            }
        }

        @JavascriptInterface
        fun call(n: String, id: String, tool: String, argsJson: String) {
            if (n != nonce) return
            worker.execute {
                val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
                val t = ToolRegistry.find(this@MainActivity, tool)
                val result = when {
                    t == null -> JSONObject().put("ok", false)
                        .put("error", "الأداة «$tool» غير متاحة أو موصلها غير مربوط (افتح ⚙ الأدوات ← الإعدادات)")
                    t.confirm && !confirm(t, args) -> JSONObject().put("ok", false).put("error", "رفض المستخدم تنفيذ هذه العملية")
                    else -> ToolRegistry.execute(this@MainActivity, tool, args)
                }
                val js = "window.__cfResult(${JSONObject.quote(id)},${JSONObject.quote(result.toString())})"
                runOnUiThread { webView.evaluateJavascript(js, null) }
            }
        }
    }

    /** نافذة موافقة أصلية لعمليات الكتابة؛ تحجب التنفيذ حتى يقرر المستخدم (أو تنتهي المهلة = رفض). */
    private fun confirm(t: ToolRegistry.Tool, args: JSONObject): Boolean {
        val latch = CountDownLatch(1)
        var allowed = false
        runOnUiThread {
            AlertDialog.Builder(this)
                .setTitle("الذكاء يطلب تنفيذ عملية")
                .setMessage(ToolRegistry.summary(this, t, args))
                .setCancelable(false)
                .setPositiveButton("سماح") { _, _ -> allowed = true; latch.countDown() }
                .setNegativeButton("رفض") { _, _ -> latch.countDown() }
                .show()
        }
        return latch.await(120, TimeUnit.SECONDS) && allowed
    }

    private fun autoIntroEnabled(): Boolean =
        getSharedPreferences(PREFS_APP, Context.MODE_PRIVATE).getBoolean("auto_intro", true)

    private fun addLog(line: String) {
        synchronized(toolLog) {
            toolLog.addLast(line)
            while (toolLog.size > 40) toolLog.removeFirst()
        }
    }

    private fun connectorStatus(): String = buildString {
        append("البحث والجلب: جاهز دائماً\n")
        append(if (AppSettings.isConnected(this@MainActivity)) "GitHub: متصل ✓ ${AppSettings.login(this@MainActivity)} — ${AppSettings.repo(this@MainActivity)}\n"
        else "GitHub: غير مربوط ✗ (الإعدادات ← GitHub)\n")
        append(if (AppSettings.isGoogleConnected(this@MainActivity)) "Google: متصل ✓ ${AppSettings.googleEmail(this@MainActivity)}\n"
        else "Google (Drive وGmail): غير مربوط ✗\n")
        append("الأدوات المتاحة الآن: ${ToolRegistry.available(this@MainActivity).size}")
    }

    private fun showMenu() {
        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        fun item(label: String, action: () -> Unit) { labels.add(label); actions.add(action) }
        item("إعادة تحميل") { webView.reload() }
        item("مسح الذاكرة المؤقتة وإعادة التحميل") {
            webView.clearCache(true)
            webView.reload()
            Toast.makeText(this, "تم مسح الذاكرة المؤقتة (تسجيل الدخول باقٍ)", Toast.LENGTH_SHORT).show()
        }
        item("نسخ رابط الصفحة") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("url", webView.url.orEmpty()))
            Toast.makeText(this, "تم النسخ", Toast.LENGTH_SHORT).show()
        }
        item("فتح الصفحة في المتصفح") { webView.url?.let { openExternal(Uri.parse(it)) } }
        item("تسجيل الخروج ومسح بيانات الموقع") {
            AlertDialog.Builder(this)
                .setTitle("مسح كل بيانات الموقع؟")
                .setMessage("تُحذف الكوكيز والتخزين المحلي فتحتاج لتسجيل الدخول من جديد.")
                .setPositiveButton("مسح") { _, _ ->
                    CookieManager.getInstance().removeAllCookies(null)
                    CookieManager.getInstance().flush()
                    android.webkit.WebStorage.getInstance().deleteAllData()
                    webView.clearCache(true)
                    getSharedPreferences(PREFS_APP, Context.MODE_PRIVATE).edit().remove(KEY_LAST_URL).apply()
                    webView.loadUrl(START_URL)
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }
        if (BuildConfig.TOOLS) {
            item("تعريف الذكاء بالأدوات (يُرسَل للشات)") {
                webView.evaluateJavascript(
                    "(window.ChatFreeAgent&&ChatFreeAgent.sendInstructions)?ChatFreeAgent.sendInstructions().then(function(r){if(!r.ok)ChatFreeNative.notify('$nonce','error',r.error)}):ChatFreeNative.notify('$nonce','error','الجسر غير محمّل بعد — انتظر اكتمال الصفحة')",
                    null
                )
            }
            item("التعريف التلقائي بالأدوات: ${if (autoIntroEnabled()) "مفعّل ✓ (اضغط للإيقاف)" else "متوقف (اضغط للتفعيل)"}") {
                val prefs = getSharedPreferences(PREFS_APP, Context.MODE_PRIVATE)
                prefs.edit().putBoolean("auto_intro", !autoIntroEnabled()).apply()
                Toast.makeText(this, if (autoIntroEnabled()) "سيُرسَل تعريف الأدوات تلقائياً في كل محادثة جديدة" else "أُوقف التعريف التلقائي", Toast.LENGTH_SHORT).show()
            }
            item("حالة المهمة البرمجية الحالية") {
                webView.evaluateJavascript("(window.ChatFreeAgent&&ChatFreeAgent.taskStatus)?ChatFreeAgent.taskStatus():0", null)
            }
            item("متابعة المهمة (إن توقفت)") {
                webView.evaluateJavascript("(window.ChatFreeAgent&&ChatFreeAgent.taskResume)?ChatFreeAgent.taskResume():0", null)
            }
            item("إيقاف المهمة البرمجية") {
                webView.evaluateJavascript("(window.ChatFreeAgent&&ChatFreeAgent.taskStop)?ChatFreeAgent.taskStop():0", null)
            }
            item("معايرة الإرسال (إن لم يرسل التطبيق النتائج وحده)") {
                webView.evaluateJavascript("(window.ChatFreeAgent&&ChatFreeAgent.calibrate)?ChatFreeAgent.calibrate():0", null)
            }
            item("حالة الموصلات") {
                AlertDialog.Builder(this).setTitle("حالة الموصلات").setMessage(connectorStatus()).setPositiveButton("حسناً", null).show()
            }
            item("سجل الأدوات") {
                val text = synchronized(toolLog) { toolLog.joinToString("\n") }.ifBlank { "لا شيء بعد" }
                AlertDialog.Builder(this).setTitle("سجل الأدوات").setMessage(text).setPositiveButton("حسناً", null).show()
            }
            item("الإعدادات والموصلات") { startActivity(Intent(this, SettingsActivity::class.java)) }
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.app_name))
            .setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .show()
    }

    private fun hostMatches(host: String, list: List<String>): Boolean =
        list.any { host == it || host.endsWith(".$it") }

    private fun isSiteHost(host: String): Boolean = hostMatches(host, SITE_HOSTS)

    private fun handleUrl(uri: Uri): Boolean {
        val host = uri.host?.lowercase() ?: return false
        if (isSiteHost(host) || hostMatches(host, AUTH_HOSTS)) return false
        if (uri.scheme == "http" || uri.scheme == "https") {
            openExternal(uri)
            return true
        }
        return false
    }

    /** الرابط الأول: رابط التطبيق إن فُتح من رابط موقعه، وإلا آخر صفحة زارها المستخدم، وإلا الرابط الافتراضي. */
    private fun initialUrl(i: Intent?): String {
        val data = i?.data
        if (data != null && (data.scheme == "https") && isSiteHost(data.host?.lowercase().orEmpty())) return data.toString()
        val last = getSharedPreferences(PREFS_APP, Context.MODE_PRIVATE).getString(KEY_LAST_URL, null)
        if (!last.isNullOrBlank() && isSiteHost(Uri.parse(last).host?.lowercase().orEmpty())) return last
        return START_URL
    }

    /** بعد كل تحديث للتطبيق تُمسح الذاكرة المؤقتة مرة واحدة (تبقى الكوكيز أي يبقى تسجيل الدخول). */
    private fun clearCacheOnUpdate() {
        val prefs = getSharedPreferences(PREFS_APP, Context.MODE_PRIVATE)
        // lastUpdateTime يتغير مع كل تثبيت/تحديث للـ APK (حتى لو بقي رقم الإصدار نفسه).
        val code = try {
            packageManager.getPackageInfo(packageName, 0).lastUpdateTime.toString()
        } catch (t: Throwable) { "" }
        if (prefs.getString(KEY_LAST_VERSION, null) != code) {
            webView.clearCache(true)
            prefs.edit().putString(KEY_LAST_VERSION, code).apply()
        }
    }

    private fun showOfflinePage(view: WebView, failedUrl: String) {
        val safe = failedUrl.replace("\\", "\\\\").replace("'", "\\'")
        val html = "<html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'></head>" +
            "<body style='background:#0a0a0b;color:#eee;font-family:sans-serif;text-align:center;padding:48px 20px'>" +
            "<h2>تعذّر الاتصال</h2><p style='color:#999'>تحقق من الإنترنت ثم أعد المحاولة.</p>" +
            "<button style='font-size:16px;padding:12px 28px;border-radius:10px;border:0;background:#eee' " +
            "onclick=\"location.href='$safe'\">إعادة المحاولة</button></body></html>"
        view.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }

    /** تنزيل الملفات عبر مدير التنزيلات مع كوكيز الجلسة (روابط blob/data غير مدعومة). */
    private fun download(url: String, userAgent: String?, contentDisposition: String?, mime: String?) {
        if (!url.startsWith("http")) {
            Toast.makeText(this, "هذا النوع من التنزيل غير مدعوم داخل التطبيق", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val name = URLUtil.guessFileName(url, contentDisposition, mime)
            val req = DownloadManager.Request(Uri.parse(url))
                .setMimeType(mime)
                .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url).orEmpty())
                .addRequestHeader("User-Agent", userAgent.orEmpty())
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
            Toast.makeText(this, "بدأ التنزيل: $name", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            openExternal(Uri.parse(url))
        }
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

    override fun onPause() {
        CookieManager.getInstance().flush()
        val url = webView.url
        if (!url.isNullOrBlank() && url.startsWith("http") && isSiteHost(Uri.parse(url).host?.lowercase().orEmpty()) && !url.contains("/login")) {
            getSharedPreferences(PREFS_APP, Context.MODE_PRIVATE).edit().putString(KEY_LAST_URL, url).apply()
        }
        super.onPause()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val data = intent?.data
        if (data != null && data.scheme == "https" && isSiteHost(data.host?.lowercase().orEmpty())) webView.loadUrl(data.toString())
    }

    override fun onDestroy() {
        worker.shutdownNow()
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
