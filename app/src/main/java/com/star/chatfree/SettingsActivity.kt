package com.star.chatfree

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * شاشة الإعدادات والموصلات. تُفتح من زر «⚙ الأدوات» أعلى الشاشة ← «الإعدادات والموصلات».
 * ثلاث بطاقات: GitHub (رابط + توكن + فرع)، Google (Drive وGmail)، البحث والجلب (جاهز بلا إعداد)،
 * وزر «فحص كل الأدوات» يجرّب كل موصل فعلياً ويعرض النتيجة سطراً سطراً.
 */
class SettingsActivity : Activity() {

    private companion object {
        const val BG = 0xFF0B1020.toInt()
        const val CARD = 0xFF161B2E.toInt()
        const val TEXT = 0xFFFFFFFF.toInt()
        const val MUTED = 0xFF9AA3BF.toInt()
        const val OK = 0xFF3FB950.toInt()
        const val BAD = 0xFFF85149.toInt()
        const val GITHUB_TOKEN_URL = "https://github.com/settings/tokens/new?scopes=repo,workflow&description=ChatFree"
        const val GOOGLE_CONSOLE_URL = "https://console.cloud.google.com/apis/credentials"
    }

    private lateinit var ghStatus: TextView
    private lateinit var gStatus: TextView
    private lateinit var testOut: TextView
    private lateinit var repoField: EditText
    private lateinit var tokenField: EditText
    private lateinit var branchField: EditText
    private lateinit var gIdField: EditText
    private lateinit var gSecretField: EditText
    private lateinit var rulesField: EditText
    private val io = Executors.newSingleThreadExecutor()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(14), dp(18), dp(14), dp(24))
        }
        root.addView(text("الأدوات والموصلات", 21f, TEXT))
        root.addView(text("اربط ما تحتاجه مرة واحدة، ثم اضغط في الشاشة الرئيسية «⚙ الأدوات ← تعريف الذكاء بالأدوات» ليعرف الذكاء ما يستطيع فعله.", 12f, MUTED, top = 4))

        // ---------- GitHub ----------
        val gh = card(root, "GitHub")
        ghStatus = text("", 13f, MUTED)
        gh.addView(ghStatus)
        gh.addView(text(
            "أين أضع التوكن؟ هنا في الحقل الثاني أدناه. للحصول عليه:\n" +
                "١) اضغط «إنشاء توكن» ← سجّل الدخول ← اضغط Generate token (الصلاحيتان repo وworkflow محددتان مسبقاً).\n" +
                "٢) انسخ التوكن الذي يبدأ بـ ghp_ أو github_pat_\n" +
                "٣) اضغط «لصق من الحافظة» ثم «ربط والتحقق».",
            12f, MUTED, top = 8
        ))
        gh.addView(row(
            button("إنشاء توكن") { open(GITHUB_TOKEN_URL) },
            button("لصق من الحافظة") { pasteInto { tokenField.setText(it.trim()) } }
        ))
        repoField = field("المستودع: owner/repo أو رابطه", AppSettings.repo(this))
        tokenField = field("التوكن (ghp_… أو github_pat_…)", "", secret = true)
        branchField = field("الفرع الافتراضي", AppSettings.branch(this))
        gh.addView(repoField); gh.addView(tokenField); gh.addView(branchField)
        gh.addView(row(button("ربط والتحقق", primary = true) { connectGithub() }, button("قطع الربط") { disconnectGithub() }))

        // ---------- Google ----------
        val g = card(root, "Google — Drive وGmail (قراءة فقط)")
        gStatus = text("", 13f, MUTED)
        g.addView(gStatus)
        g.addView(text(
            "يحتاج إعداداً لمرة واحدة في Google Cloud (مجاني):\n" +
                "١) أنشئ مشروعاً، ثم فعّل Gmail API وGoogle Drive API.\n" +
                "٢) شاشة الموافقة OAuth: النوع External، وأضف بريدك ضمن Test users.\n" +
                "٣) Credentials ← Create credentials ← OAuth client ID ← النوع Desktop app.\n" +
                "٤) الصق Client ID وClient secret أدناه ثم اضغط «ربط حساب Google» وأكمل الموافقة في المتصفح.",
            12f, MUTED, top = 8
        ))
        g.addView(row(button("فتح Google Cloud") { open(GOOGLE_CONSOLE_URL) }))
        gIdField = field("Client ID", AppSettings.googleClientId(this))
        gSecretField = field("Client secret", AppSettings.googleClientSecret(this), secret = true)
        g.addView(gIdField); g.addView(gSecretField)
        g.addView(row(button("ربط حساب Google", primary = true) { connectGoogle() }, button("قطع الربط") { disconnectGoogle() }))

        // ---------- البحث والجلب ----------
        val w = card(root, "البحث في الويب وقراءة الصفحات")
        w.addView(text("جاهز دون أي إعداد. تعمل الطلبات من التطبيق نفسه فلا يحجبها المتصفح (CORS)، وتُرفض العناوين الداخلية.", 12f, MUTED))

        // ---------- قواعد العمل ----------
        val rules = card(root, "قواعد عمل إضافية للذكاء")
        rules.addView(text("تُلحق بتعليمات الذكاء في كل محادثة (القواعد الأساسية: خطة بمراحل ← فرع ← تعديل ← رفع واحد ← مراقبة البناء ← إصلاح ← دمج). اكتب هنا تفضيلاتك، مثل: «اكتب رسائل الـ commit بالإنجليزية» أو «لا تلمس مجلد gateway».", 12f, MUTED))
        rulesField = field("قواعد إضافية (اختياري)", AppSettings.customRules(this)).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            gravity = Gravity.TOP
        }
        rules.addView(rulesField)
        rules.addView(row(button("حفظ القواعد", primary = true) {
            AppSettings.setCustomRules(this, rulesField.text.toString()); toast("حُفظت — تسري على المحادثات الجديدة")
        }))

        // ---------- الفحص ----------
        val t = card(root, "فحص الأدوات")
        t.addView(text("يجرّب كل موصل فعلياً (بحث ويب، GitHub، Drive، Gmail) ويعرض النتيجة.", 12f, MUTED))
        t.addView(row(button("فحص كل الأدوات", primary = true) { testAll() }))
        testOut = text("", 12f, TEXT, top = 6)
        t.addView(testOut)
        t.addView(text("أي عملية كتابة (حفظ ملف، فرع، PR، بناء) تظهر لك نافذة «سماح / رفض» قبل التنفيذ دائماً.", 11f, MUTED, top = 6))

        root.addView(row(button("رجوع") { finish() }))
        setContentView(ScrollView(this).apply { setBackgroundColor(BG); addView(root) })
        refresh()
    }

    // ---------- بناء الواجهة ----------

    private fun text(s: String, size: Float, color: Int, top: Int = 0): TextView = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        setLineSpacing(0f, 1.15f)
        setPadding(0, dp(top), 0, 0)
    }

    private fun card(parent: LinearLayout, title: String): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(CARD) }
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }
        c.addView(text(title, 16f, TEXT))
        parent.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(14)
        })
        return c
    }

    private fun field(hint: String, value: String, secret: Boolean = false): EditText = EditText(this).apply {
        this.hint = hint
        setText(value)
        textSize = 13f
        setTextColor(TEXT)
        setHintTextColor(MUTED)
        if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
    }

    private fun button(label: String, primary: Boolean = false, action: () -> Unit): Button = Button(this).apply {
        text = label
        textSize = 12f
        isAllCaps = false
        setTextColor(if (primary) 0xFF0B1020.toInt() else TEXT)
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(if (primary) 0xFFEDEDED.toInt() else 0xFF252C45.toInt())
        }
        setOnClickListener { action() }
    }

    private fun row(vararg views: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(8), 0, 0)
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) marginStart = dp(8)
            })
        }
    }

    // ---------- العمليات ----------

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    private fun open(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { toast("لا يوجد متصفح") }
    }

    private fun pasteInto(set: (String) -> Unit) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        if (t.isBlank()) toast("الحافظة فارغة — انسخ التوكن أولاً") else set(t)
    }

    private fun refresh() {
        val gh = AppSettings.isConnected(this)
        ghStatus.text = if (gh) "● متصل: ${AppSettings.login(this)} — ${AppSettings.repo(this)} (فرع ${AppSettings.branch(this)})"
        else "● غير مربوط — الصق التوكن أدناه ثم «ربط والتحقق»"
        ghStatus.setTextColor(if (gh) OK else BAD)
        val g = AppSettings.isGoogleConnected(this)
        gStatus.text = if (g) "● متصل: ${AppSettings.googleEmail(this)}" else "● غير مربوط"
        gStatus.setTextColor(if (g) OK else BAD)
    }

    private fun normalizeRepo(input: String): String {
        var v = input.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.")
        if (v.startsWith("github.com/")) v = v.removePrefix("github.com/")
        v = v.trim('/').removeSuffix(".git")
        val parts = v.split('/').filter { it.isNotBlank() }
        return if (parts.size >= 2) "${parts[0]}/${parts[1]}" else ""
    }

    private fun connectGithub() {
        val token = tokenField.text.toString().trim().ifBlank { AppSettings.token(this) }
        if (token.isBlank()) { toast("الصق التوكن أولاً"); return }
        val repo = normalizeRepo(repoField.text.toString())
        if (repo.isBlank()) { toast("رابط المستودع غير صالح — استخدم owner/repo"); return }
        ghStatus.text = "جارٍ التحقق…"; ghStatus.setTextColor(MUTED)
        GitHubClient(token).login { r ->
            r.fold(
                onSuccess = { login ->
                    if (login.isBlank()) { ghStatus.text = "● التوكن غير صالح"; ghStatus.setTextColor(BAD); return@fold }
                    AppSettings.setToken(this, token); AppSettings.setLogin(this, login)
                    AppSettings.setRepo(this, repo); AppSettings.setBranch(this, branchField.text.toString())
                    tokenField.setText("")
                    refresh(); toast("تم الربط كـ $login")
                },
                onFailure = { ghStatus.text = "● فشل: ${it.message.orEmpty().take(160)}"; ghStatus.setTextColor(BAD) }
            )
        }
    }

    private fun disconnectGithub() { AppSettings.clear(this); tokenField.setText(""); refresh() }

    private fun connectGoogle() {
        AppSettings.setGoogleClient(this, gIdField.text.toString(), gSecretField.text.toString())
        gStatus.text = "● أكمل الموافقة في المتصفح ثم ارجع إلى التطبيق…"; gStatus.setTextColor(MUTED)
        GoogleClient.startAuth(this) { r ->
            r.fold(
                onSuccess = { refresh(); toast("تم ربط $it") },
                onFailure = { gStatus.text = "● فشل: ${it.message.orEmpty().take(160)}"; gStatus.setTextColor(BAD) }
            )
        }
    }

    private fun disconnectGoogle() { AppSettings.clearGoogle(this); refresh() }

    private fun testAll() {
        testOut.text = "جارٍ الفحص…"
        io.execute {
            val checks = listOf(
                Triple("بحث الويب", "web_search", JSONObject().put("query", "Android WebView")),
                Triple("جلب صفحة", "web_fetch", JSONObject().put("url", "https://example.com")),
                Triple("مساحة العمل", "fs_write", JSONObject().put("path", ".selftest/a.txt").put("content", "ok")),
                Triple("GitHub + صلاحية الكتابة", "github_whoami", JSONObject()),
                Triple("Drive", "drive_search", JSONObject().put("text", "").put("max", 1)),
                Triple("Gmail", "gmail_search", JSONObject().put("query", "in:inbox").put("max", 1))
            )
            val lines = checks.map { (label, tool, args) ->
                if (ToolRegistry.find(this, tool) == null) "– $label: غير مربوط"
                else {
                    val r = ToolRegistry.execute(this, tool, args)
                    if (r.optBoolean("ok")) "✓ $label: ${if (tool == "github_whoami") r.optString("data").lines().last().take(160) else "يعمل"}" else "✗ $label: ${r.optString("error").take(140)}"
                }
            }
            runOnUiThread { testOut.text = lines.joinToString("\n") }
        }
    }
}
