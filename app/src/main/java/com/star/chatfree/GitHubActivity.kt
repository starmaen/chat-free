package com.star.chatfree

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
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
import java.io.File

/**
 * شاشة ربط Chat Free بـ GitHub:
 * - حفظ توكن Personal Access Token محلياً (SharedPreferences خاصة بالتطبيق).
 * - قراءة الحساب والمستودعات والفروع ومحتويات المجلدات والملفات.
 * - كتابة/تحديث ملف = commit على الفرع المحدد.
 * - إنشاء فرع، تشغيل بناء GitHub Actions، متابعة آخر عمليات البناء.
 * - تنزيل المستودع كأرشيف ZIP (clone مبسّط) إلى مجلد التطبيق.
 *
 * كل الشبكة تمر عبر GitHubClient (خيوط خلفية) والنتيجة تعود على الخيط الرئيسي.
 */
class GitHubActivity : Activity() {

    companion object {
        private const val PREFS = "chatfree_github"
        private const val KEY_TOKEN = "token"
        private const val KEY_REPO = "repo"
        private const val KEY_BRANCH = "branch"
        private const val DEFAULT_REPO = "starmaen/chat-free"
        private const val DEFAULT_BRANCH = "main"
        private const val WORKFLOW_FILE = "build.yml"
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var client: GitHubClient
    private lateinit var output: TextView
    private lateinit var tokenField: EditText
    private lateinit var repoField: EditText
    private lateinit var branchField: EditText
    private lateinit var pathField: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        client = GitHubClient(prefs.getString(KEY_TOKEN, "").orEmpty())

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        val pad = (12 * resources.displayMetrics.density).toInt()
        root.setPadding(pad, pad, pad, pad)

        tokenField = makeField(
            "GitHub Token (ghp_… / github_pat_…)",
            prefs.getString(KEY_TOKEN, "").orEmpty(),
            true
        )
        repoField = makeField(
            "owner/repo",
            prefs.getString(KEY_REPO, DEFAULT_REPO).orEmpty(),
            false
        )
        branchField = makeField(
            "branch",
            prefs.getString(KEY_BRANCH, DEFAULT_BRANCH).orEmpty(),
            false
        )
        pathField = makeField("path (مثال: app/src/main)", "", false)

        root.addView(tokenField)
        root.addView(row(button(R.string.gh_save_token) { saveToken() }, button(R.string.gh_whoami) { whoAmI() }))
        root.addView(row(button(R.string.gh_repos) { listRepos() }))
        root.addView(repoField)
        root.addView(branchField)
        root.addView(row(button(R.string.gh_branches) { listBranches() }, button(R.string.gh_new_branch) { createBranch() }))
        root.addView(pathField)
        root.addView(row(button(R.string.gh_browse) { browse() }, button(R.string.gh_read_file) { readFileDialog() }))
        root.addView(row(button(R.string.gh_write_file) { writeFileDialog() }, button(R.string.gh_build_now) { dispatch() }))
        root.addView(row(button(R.string.gh_runs) { runs() }, button(R.string.gh_download) { download() }))

        output = TextView(this)
        output.setTextIsSelectable(true)
        output.textSize = 12f
        val scroll = ScrollView(this)
        scroll.addView(output)
        root.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        setContentView(root)
        log(getString(R.string.gh_ready))
    }

    // ---------- بناء الواجهة ----------

    private fun makeField(hint: String, value: String, secret: Boolean): EditText {
        val e = EditText(this)
        e.hint = hint
        e.setText(value)
        e.textSize = 13f
        if (secret) {
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        return e
    }

    private fun button(labelRes: Int, action: () -> Unit): Button {
        val b = Button(this)
        b.text = getString(labelRes)
        b.textSize = 11f
        b.isAllCaps = false
        b.setOnClickListener { action() }
        return b
    }

    private fun row(vararg views: View): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        for (v in views) {
            r.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return r
    }

    private fun log(message: String) {
        output.append(message + "\n")
    }

    private fun repoOrWarn(): String? {
        val repo = repoField.text.toString().trim()
        if (repo.isEmpty() || !repo.contains("/")) {
            log(getString(R.string.gh_need_repo))
            return null
        }
        return repo
    }

    private fun branch(): String {
        val b = branchField.text.toString().trim()
        return if (b.isEmpty()) DEFAULT_BRANCH else b
    }

    // ---------- العمليات ----------

    private fun saveToken() {
        val t = tokenField.text.toString().trim()
        prefs.edit().putString(KEY_TOKEN, t).apply()
        client = GitHubClient(t)
        log(if (t.isEmpty()) getString(R.string.gh_token_cleared) else getString(R.string.gh_token_saved))
    }

    private fun whoAmI() {
        client.login { r ->
            r.fold(
                onSuccess = { log(getString(R.string.gh_user, it)) },
                onFailure = { log(getString(R.string.gh_error, it.message.orEmpty())) }
            )
        }
    }

    private fun listRepos() {
        client.repos { r ->
            r.fold(
                onSuccess = { list ->
                    log(getString(R.string.gh_repo_count, list.size))
                    for (repo in list) {
                        val lock = if (repo.isPrivate) " (خاص)" else ""
                        log("• ${repo.fullName} [${repo.defaultBranch}]$lock")
                    }
                },
                onFailure = { log(getString(R.string.gh_error, it.message.orEmpty())) }
            )
        }
    }

    private fun listBranches() {
        val repo = repoOrWarn() ?: return
        client.branches(repo) { r ->
            r.fold(
                onSuccess = { log(getString(R.string.gh_branch_list, repo, it.joinToString(", "))) },
                onFailure = { log(getString(R.string.gh_error, it.message.orEmpty())) }
            )
        }
    }

    private fun createBranch() {
        val repo = repoOrWarn() ?: return
        val input = EditText(this)
        input.hint = getString(R.string.gh_new_branch_hint)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.gh_new_branch_from, branch()))
            .setView(input)
            .setPositiveButton(getString(R.string.gh_create)) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) return@setPositiveButton
                client.createBranch(repo, name, branch()) { r ->
                    r.fold(
                        onSuccess = { log(getString(R.string.gh_branch_created, name)) },
                        onFailure = { log(getString(R.string.gh_error, it.message.orEmpty())) }
                    )
                }
            }
            .setNegativeButton(getString(R.string.gh_cancel), null)
            .show()
    }

    private fun browse() {
        val repo = repoOrWarn() ?: return
        val path = pathField.text.toString().trim()
        client.listDir(repo, path, branch()) { r ->
            r.fold(
                onSuccess = { entries ->
                    log(getString(R.string.gh_dir_header, path, branch(), entries.size))
                    for (e in entries) {
                        val kind = if (e.type == "dir") getString(R.string.gh_dir) else getString(R.string.gh_file)
                        log("$kind ${e.path}")
                    }
                },
                onFailure = { log(getString(R.string.gh_error, it.message.orEmpty())) }
            )
        }
    }

    private fun readFileDialog() {
        val repo = repoOrWarn() ?: return
        val input = EditText(this)
        input.hint = getString(R.string.gh_path_hint)
        input.setText(pathField.text.toString().trim())
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.gh_read_file))
            .setView(input)
            .setPositiveButton(getString(R.string.gh_read)) { _, _ ->
                val p = input.text.toString().trim()
                if (p.isEmpty()) return@setPositiveButton
                client.readFile(repo, p, branch()) { r ->
                    r.fold(
                        onSuccess = { f ->
                            log(getString(R.string.gh_file_header, f.path, f.text.length))
                            log(f.text.take(4000))
                        },
                        onFailure = { log(getString(R.string.gh_error, it.message.orEmpty())) }
                    )
                }
            }
            .setNegativeButton(getString(R.string.gh_cancel), null)
            .show()
    }

    private fun writeFileDialog() {
        val repo = repoOrWarn() ?: return
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val pathIn = EditText(this)
        pathIn.hint = getString(R.string.gh_path_hint)
        val bodyIn = EditText(this)
        bodyIn.hint = getString(R.string.gh_content_hint)
        bodyIn.minLines = 5
        bodyIn.gravity = Gravity.TOP or Gravity.START
        box.addView(pathIn)
        box.addView(bodyIn)

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.gh_write_file))
            .setView(box)
            .setPositiveButton(getString(R.string.gh_commit)) { _, _ ->
                val p = pathIn.text.toString().trim()
                if (p.isEmpty()) return@setPositiveButton
                val text = bodyIn.text.toString()
                val target = branch()
                // قراءة الـ sha إن كان الملف موجوداً (تحديث) وإلا إنشاء جديد.
                client.readFile(repo, p, target) { existing ->
                    val sha = existing.getOrNull()?.sha
                    client.writeFile(
                        repo,
                        p,
                        text,
                        getString(R.string.gh_commit_message, p),
                        target,
                        sha
                    ) { r ->
                        r.fold(
                            onSuccess = { log(getString(R.string.gh_committed, it)) },
                            onFailure = { log(getString(R.string.gh_error, it.message.orEmpty())) }
                        )
                    }
                }
            }
            .setNegativeButton(getString(R.string.gh_cancel), null)
            .show()
    }

    private fun dispatch() {
        val repo = repoOrWarn() ?: return
        client.dispatchBuild(repo, WORKFLOW_FILE, branch()) { r ->
            r.fold(
                onSuccess = { log(getString(R.string.gh_build_started, branch())) },
                onFailure = { log(getString(R.string.gh_error, it.message.orEmpty())) }
            )
        }
    }

    private fun runs() {
        val repo = repoOrWarn() ?: return
        client.latestRuns(repo) { r ->
            r.fold(
                onSuccess = { list ->
                    log(getString(R.string.gh_runs_header, list.size))
                    for (run in list) {
                        log("#${run.id} ${run.title} — ${run.status}/${run.conclusion} @${run.branch}")
                    }
                },
                onFailure = { log(getString(R.string.gh_error, it.message.orEmpty())) }
            )
        }
    }

    private fun download() {
        val repo = repoOrWarn() ?: return
        val base = getExternalFilesDir(null) ?: filesDir
        val dir = File(base, "repos")
        client.downloadArchive(repo, branch(), dir) { r ->
            r.fold(
                onSuccess = { f ->
                    log(getString(R.string.gh_downloaded, f.absolutePath, f.length() / 1024))
                },
                onFailure = { log(getString(R.string.gh_error, it.message.orEmpty())) }
            )
        }
    }

    override fun onPause() {
        super.onPause()
        prefs.edit()
            .putString(KEY_REPO, repoField.text.toString().trim())
            .putString(KEY_BRANCH, branchField.text.toString().trim())
            .apply()
    }
}
