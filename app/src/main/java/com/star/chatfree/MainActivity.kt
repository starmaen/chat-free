package com.star.chatfree

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
        private const val START_URL = "https://www.toolxz.com/chat"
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
            text = "⚙ الأدوات"
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(0xE6161B2E.toInt())
                setStroke(dp(1), 0xFF3A4260.toInt())
            }
            setOnClickListener { showMenu() }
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
            if (kind == "error") runOnUiThread { Toast.makeText(this@MainActivity, text, Toast.LENGTH_LONG).show() }
        }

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
        val items = arrayOf(
            "تعريف الذكاء بالأدوات (يُرسَل للشات)",
            "حالة الموصلات",
            "سجل الأدوات",
            "الإعدادات والموصلات"
        )
        AlertDialog.Builder(this)
            .setTitle("الأدوات")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> webView.evaluateJavascript(
                        "(window.ChatFreeAgent&&ChatFreeAgent.sendInstructions)?ChatFreeAgent.sendInstructions().then(function(r){if(!r.ok)ChatFreeNative.notify('$nonce','error',r.error)}):ChatFreeNative.notify('$nonce','error','الجسر غير محمّل بعد — انتظر اكتمال الصفحة')",
                        null
                    )
                    1 -> AlertDialog.Builder(this).setTitle("حالة الموصلات").setMessage(connectorStatus()).setPositiveButton("حسناً", null).show()
                    2 -> {
                        val text = synchronized(toolLog) { toolLog.joinToString("\n") }.ifBlank { "لا شيء بعد" }
                        AlertDialog.Builder(this).setTitle("سجل الأدوات").setMessage(text).setPositiveButton("حسناً", null).show()
                    }
                    else -> startActivity(Intent(this, SettingsActivity::class.java))
                }
            }
            .show()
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
