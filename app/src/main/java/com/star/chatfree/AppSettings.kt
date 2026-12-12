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

    private const val KEY_G_ID = "google_client_id"
    private const val KEY_G_SECRET = "google_client_secret"
    private const val KEY_G_REFRESH = "google_refresh_token"
    private const val KEY_G_ACCESS = "google_access_token"
    private const val KEY_G_EXPIRES = "google_access_expires"
    private const val KEY_G_EMAIL = "google_email"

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

    // ---------- Google (Drive + Gmail) ----------

    fun googleClientId(c: Context): String = prefs(c).getString(KEY_G_ID, "").orEmpty()
    fun googleClientSecret(c: Context): String = prefs(c).getString(KEY_G_SECRET, "").orEmpty()

    fun setGoogleClient(c: Context, id: String, secret: String) {
        prefs(c).edit().putString(KEY_G_ID, id.trim()).putString(KEY_G_SECRET, secret.trim()).apply()
    }

    fun googleRefresh(c: Context): String = prefs(c).getString(KEY_G_REFRESH, "").orEmpty()
    fun googleAccess(c: Context): String = prefs(c).getString(KEY_G_ACCESS, "").orEmpty()
    fun googleExpires(c: Context): Long = prefs(c).getLong(KEY_G_EXPIRES, 0L)
    fun googleEmail(c: Context): String = prefs(c).getString(KEY_G_EMAIL, "").orEmpty()

    fun setGoogleTokens(c: Context, access: String, expiresAtMs: Long, refresh: String?) {
        val e = prefs(c).edit().putString(KEY_G_ACCESS, access).putLong(KEY_G_EXPIRES, expiresAtMs)
        if (!refresh.isNullOrBlank()) e.putString(KEY_G_REFRESH, refresh)
        e.apply()
    }

    fun setGoogleEmail(c: Context, email: String) {
        prefs(c).edit().putString(KEY_G_EMAIL, email).apply()
    }

    /** «متصل» = رمز تحديث محفوظ + بريد تحقق منه Google فعلاً. */
    fun isGoogleConnected(c: Context): Boolean = googleRefresh(c).isNotBlank() && googleEmail(c).isNotBlank()

    fun clearGoogle(c: Context) {
        prefs(c).edit().remove(KEY_G_REFRESH).remove(KEY_G_ACCESS).remove(KEY_G_EXPIRES).remove(KEY_G_EMAIL).apply()
    }

    // ---------- قواعد عمل إضافية يكتبها المستخدم وتُلحق بتعليمات الذكاء ----------

    fun customRules(c: Context): String = prefs(c).getString("custom_rules", "").orEmpty()

    fun setCustomRules(c: Context, rules: String) {
        prefs(c).edit().putString("custom_rules", rules.trim().take(2000)).apply()
    }
}
