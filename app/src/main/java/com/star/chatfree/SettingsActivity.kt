package com.star.chatfree

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * الإعدادات البدائية (تُفتح من الترس الناعم فقط، لا من الواجهة الرئيسية).
 *
 * المحتوى: رابط المستودع + التوكن + الفرع، وزر «ربط» يجري تحققاً حقيقياً
 * (GET /user) ثم يحفظ كل شيء على الجهاز، وزر «قطع الربط» يمسح التوكن.
 *
 * لا يوجد هنا أي استعراض مجلدات أو لوحة أوامر: الربط يُمنح مرة واحدة،
 * والوكيل نفسه يستخدم الجسر الداخلي (window.ChatFreeAgent) للعمل على المستودع.
 */
class SettingsActivity : Activity() {

    private lateinit var tokenField: EditText
    private lateinit var repoField: EditText
    private lateinit var branchField: EditText
    private lateinit var statusView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        val pad = (16 * resources.displayMetrics.density).toInt()
        root.setPadding(pad, pad, pad, pad)

        val title = TextView(this).apply {
            text = getString(R.string.settings_title)
            textSize = 20f
        }
        root.addView(title)

        // ---------- قسم GitHub ----------
        root.addView(section(getString(R.string.settings_github_section)))

        statusView = TextView(this).apply {
            textSize = 13f
            setPadding(0, 0, 0, pad / 2)
        }
        root.addView(statusView)

        repoField = field(
            getString(R.string.settings_github_repo_hint),
            AppSettings.repo(this)
        )
        root.addView(repoField)

        tokenField = field(
            getString(R.string.settings_github_token_hint),
            AppSettings.token(this),
            secret = true
        )
        root.addView(tokenField)

        branchField = field(getString(R.string.settings_github_branch_hint), AppSettings.branch(this))
        root.addView(branchField)

        root.addView(
            row(
                button(getString(R.string.settings_connect)) { connect() },
                button(getString(R.string.settings_disconnect)) { disconnect() }
            )
        )

        root.addView(
            TextView(this).apply {
                text = getString(R.string.settings_github_help)
                textSize = 12f
                setPadding(0, pad / 2, 0, pad)
            }
        )

        root.addView(
            row(button(getString(R.string.cancel)) { finish() })
        )

        val scroll = ScrollView(this)
        scroll.addView(root)
        setContentView(scroll)

        refreshStatus()
    }

    // ---------- بناء الواجهة ----------

    private fun section(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 15f
        setPadding(
            0,
            (12 * resources.displayMetrics.density).toInt(),
            0,
            (6 * resources.displayMetrics.density).toInt()
        )
    }

    private fun field(hint: String, value: String, secret: Boolean = false): EditText =
        EditText(this).apply {
            this.hint = hint
            setText(value)
            textSize = 13f
            if (secret) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
        }

    private fun button(label: String, action: () -> Unit): Button = Button(this).apply {
        text = label
        textSize = 12f
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun row(vararg views: android.view.View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        for (v in views) {
            addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    // ---------- العمليات ----------

    private fun refreshStatus() {
        statusView.text = if (AppSettings.isConnected(this)) {
            getString(R.string.settings_connected, AppSettings.login(this), AppSettings.repo(this))
        } else {
            getString(R.string.settings_disconnected)
        }
    }

    /** ربط حقيقي: تحقق من التوكن (GET /user) ثم حفظ الرابط والتوكن والفرع. */
    private fun connect() {
        val token = tokenField.text.toString().trim()
        if (token.isBlank()) {
            toast(getString(R.string.bridge_no_token))
            return
        }
        val repo = normalizeRepo(repoField.text.toString())
        if (repo.isBlank()) {
            toast(getString(R.string.bridge_bad_repo))
            return
        }
        statusView.text = getString(R.string.settings_testing)
        GitHubClient(token).login { result ->
            result.fold(
                onSuccess = { login ->
                    AppSettings.setToken(this, token)
                    AppSettings.setLogin(this, login)
                    AppSettings.setRepo(this, repo)
                    AppSettings.setBranch(this, branchField.text.toString())
                    repoField.setText(AppSettings.repo(this))
                    branchField.setText(AppSettings.branch(this))
                    refreshStatus()
                    toast(getString(R.string.settings_test_ok, login))
                },
                onFailure = {
                    statusView.text =
                        getString(R.string.settings_test_fail, it.message.orEmpty())
                    toast(getString(R.string.settings_test_fail, it.message.orEmpty()))
                }
            )
        }
    }

    private fun disconnect() {
        AppSettings.clear(this)
        tokenField.setText("")
        refreshStatus()
        toast(getString(R.string.settings_disconnected))
    }

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    /**
     * يطبّع رابط المستودع إلى "owner/repo" داخل هذه الشاشة نفسها
     * (نسخة محلية حتى لا تعتمد على دالة خاصة بملف آخر).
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
}
