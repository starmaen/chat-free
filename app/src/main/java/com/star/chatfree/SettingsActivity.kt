package com.star.chatfree

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * الإعدادات الداخلية للتطبيق (تُفتح من الترس الناعم فقط، لا من الواجهة الرئيسية).
 *
 * المحتوى:
 * - ربط GitHub: توكن + حفظ + اختبار اتصال حقيقي (GET /user) + المستودع + الفرع.
 * - إعدادات الوكيل: رابط API + تفعيل الإشعارات.
 *
 * لا يوجد هنا أي استعراض مجلدات أو لوحة أوامر: الربط يُمنح مرة واحدة بالتوكن،
 * والوكيل نفسه يستخدم الجسر الداخلي (window.ChatFreeAgent) للعمل على المستودع.
 */
class SettingsActivity : Activity() {

    private lateinit var tokenField: EditText
    private lateinit var repoField: EditText
    private lateinit var branchField: EditText
    private lateinit var agentField: EditText
    private lateinit var notificationsSwitch: Switch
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

        tokenField = field(
            getString(R.string.settings_github_token_hint),
            AppSettings.token(this),
            secret = true
        )
        root.addView(tokenField)

        root.addView(
            row(
                button(getString(R.string.save)) { saveToken() },
                button(getString(R.string.settings_github_test)) { testConnection() }
            )
        )

        repoField = field(getString(R.string.settings_github_repo_hint), AppSettings.repo(this))
        branchField = field(getString(R.string.settings_github_branch_hint), AppSettings.branch(this))
        root.addView(repoField)
        root.addView(branchField)

        root.addView(
            TextView(this).apply {
                text = getString(R.string.settings_github_help)
                textSize = 12f
                setPadding(0, pad / 2, 0, pad)
            }
        )

        // ---------- قسم الوكيل ----------
        root.addView(section(getString(R.string.settings_agent_section)))
        agentField = field(getString(R.string.settings_agent_url_hint), AppSettings.agentUrl(this))
        root.addView(agentField)

        notificationsSwitch = Switch(this).apply {
            text = getString(R.string.settings_notifications)
            textSize = 13f
            isChecked = AppSettings.notifications(this@SettingsActivity)
        }
        root.addView(notificationsSwitch)

        root.addView(
            row(
                button(getString(R.string.settings_save_all)) { saveAll() },
                button(getString(R.string.cancel)) { finish() }
            )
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
        setPadding(0, (12 * resources.displayMetrics.density).toInt(), 0, (6 * resources.displayMetrics.density).toInt())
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
            getString(R.string.settings_connected, AppSettings.repo(this))
        } else {
            getString(R.string.settings_disconnected)
        }
    }

    private fun saveToken() {
        AppSettings.setToken(this, tokenField.text.toString())
        refreshStatus()
        toast(getString(R.string.gh_token_saved))
    }

    /** اختبار حقيقي: استدعاء GET /user بالتوكن المحفوظ. */
    private fun testConnection() {
        val token = tokenField.text.toString().trim()
        if (token.isBlank()) {
            toast(getString(R.string.bridge_no_token))
            return
        }
        AppSettings.setToken(this, token)
        statusView.text = getString(R.string.settings_testing)
        GitHubClient(token).login { result ->
            result.fold(
                onSuccess = {
                    statusView.text = getString(R.string.settings_test_ok, it)
                    toast(getString(R.string.settings_test_ok, it))
                },
                onFailure = {
                    statusView.text = getString(R.string.settings_test_fail, it.message.orEmpty())
                    toast(getString(R.string.settings_test_fail, it.message.orEmpty()))
                }
            )
        }
    }

    private fun saveAll() {
        AppSettings.setToken(this, tokenField.text.toString())
        AppSettings.setRepo(this, repoField.text.toString())
        AppSettings.setBranch(this, branchField.text.toString())
        AppSettings.setAgentUrl(this, agentField.text.toString())
        AppSettings.setNotifications(this, notificationsSwitch.isChecked)
        refreshStatus()
        toast(getString(R.string.settings_saved))
    }

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
    }
}
