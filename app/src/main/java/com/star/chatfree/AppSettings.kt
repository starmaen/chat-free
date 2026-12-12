package com.star.chatfree

import android.content.Context
import android.content.SharedPreferences

/**
 * تخزين إعدادات التطبيق محلياً (SharedPreferences خاصة بالتطبيق فقط).
 * - توكن GitHub لا يخرج من الجهاز ولا يُسجَّل في أي سجل.
 * - كل الوصول يمر من هنا حتى تستخدمه الواجهة والجسر الداخلي معاً.
 *
 * «متصل» تعني: توكن محفوظ + تحقق ناجح من GitHub (اسم مستخدم محفوظ).
 * مجرد وجود توكن غير فارغ لا يكفي، حتى لا تظهر حالة اتصال كاذبة.
 */
object AppSettings {

    private const val PREFS = "chatfree_prefs"

    private const val KEY_TOKEN = "github_token"
    private const val KEY_LOGIN = "github_login"
    private const val KEY_REPO = "github_repo"
    private const val KEY_BRANCH = "github_branch"

    const val DEFAULT_REPO = "starmaen/chat-free"
    const val DEFAULT_BRANCH = "main"

    private fun prefs(c: Context): SharedPreferences =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun token(c: Context): String = prefs(c).getString(KEY_TOKEN, "").orEmpty()

    fun setToken(c: Context, value: String) {
        prefs(c).edit().putString(KEY_TOKEN, value.trim()).apply()
    }

    /** اسم مستخدم GitHub الذي نجح التحقق به (فارغ = لم يُتحقق بعد). */
    fun login(c: Context): String = prefs(c).getString(KEY_LOGIN, "").orEmpty()

    fun setLogin(c: Context, value: String) {
        prefs(c).edit().putString(KEY_LOGIN, value.trim()).apply()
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

    /** الربط حقيقي فقط إذا كان هناك توكن محفوظ وتحقق ناجح سابق. */
    fun isConnected(c: Context): Boolean = token(c).isNotBlank() && login(c).isNotBlank()

    /** قطع الربط: يمسح التوكن واسم المستخدم المتحقق. */
    fun clear(c: Context) {
        prefs(c).edit().remove(KEY_TOKEN).remove(KEY_LOGIN).apply()
    }
}
