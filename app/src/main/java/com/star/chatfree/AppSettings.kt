package com.star.chatfree

import android.content.Context
import android.content.SharedPreferences

/**
 * تخزين إعدادات التطبيق محلياً (SharedPreferences خاصة بالتطبيق فقط).
 * - توكن GitHub لا يخرج من الجهاز ولا يُسجَّل في أي سجل.
 * - كل الوصول يمر من هنا حتى تستخدمه الواجهة والجسر الداخلي معاً.
 */
object AppSettings {

    private const val PREFS = "chatfree_prefs"

    private const val KEY_TOKEN = "github_token"
    private const val KEY_REPO = "github_repo"
    private const val KEY_BRANCH = "github_branch"
    private const val KEY_AGENT_URL = "agent_url"
    private const val KEY_NOTIFICATIONS = "notifications"

    const val DEFAULT_REPO = "starmaen/chat-free"
    const val DEFAULT_BRANCH = "main"

    private fun prefs(c: Context): SharedPreferences =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun token(c: Context): String = prefs(c).getString(KEY_TOKEN, "").orEmpty()

    fun setToken(c: Context, value: String) {
        prefs(c).edit().putString(KEY_TOKEN, value.trim()).apply()
    }

    fun repo(c: Context): String {
        val v = prefs(c).getString(KEY_REPO, DEFAULT_REPO).orEmpty().trim()
        return if (v.isBlank()) DEFAULT_REPO else v
    }

    fun setRepo(c: Context, value: String) {
        val v = value.trim()
        prefs(c).edit().putString(KEY_REPO, if (v.isBlank()) DEFAULT_REPO else v).apply()
    }

    fun branch(c: Context): String {
        val v = prefs(c).getString(KEY_BRANCH, DEFAULT_BRANCH).orEmpty().trim()
        return if (v.isBlank()) DEFAULT_BRANCH else v
    }

    fun setBranch(c: Context, value: String) {
        val v = value.trim()
        prefs(c).edit().putString(KEY_BRANCH, if (v.isBlank()) DEFAULT_BRANCH else v).apply()
    }

    fun agentUrl(c: Context): String = prefs(c).getString(KEY_AGENT_URL, "").orEmpty()

    fun setAgentUrl(c: Context, value: String) {
        prefs(c).edit().putString(KEY_AGENT_URL, value.trim()).apply()
    }

    fun notifications(c: Context): Boolean = prefs(c).getBoolean(KEY_NOTIFICATIONS, true)

    fun setNotifications(c: Context, value: Boolean) {
        prefs(c).edit().putBoolean(KEY_NOTIFICATIONS, value).apply()
    }

    /** الربط حقيقي فقط إذا كان هناك توكن محفوظ. */
    fun isConnected(c: Context): Boolean = token(c).isNotBlank()
}
