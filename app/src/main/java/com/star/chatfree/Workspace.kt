package com.star.chatfree

import android.content.Context
import java.io.File
import java.util.zip.ZipInputStream

/**
 * مساحة عمل محلية داخل مخزن التطبيق الخاص (files/workspace) — «البيئة المحلية» التي يعمل عليها الذكاء:
 * يستنسخ مستودعاً إليها، يقرأ ويعدّل الملفات، ثم يرفع التغييرات إلى GitHub.
 * كل المسارات نسبية ومحصورة داخل المساحة (لا خروج بـ ..).
 */
object Workspace {
    private const val MAX_FILE_BYTES = 1_500_000
    private const val MAX_ZIP_FILES = 6000
    private const val MAX_ZIP_BYTES = 120L * 1024 * 1024
    private val SKIP_DIRS = setOf(".git", "build", ".gradle", "node_modules", ".idea", ".cxx")

    fun root(c: Context): File = File(c.filesDir, "workspace").apply { mkdirs() }

    fun resolve(c: Context, rel: String): File {
        val r = root(c).canonicalFile
        val f = File(r, rel.trim().trimStart('/')).canonicalFile
        require(f == r || f.path.startsWith(r.path + File.separator)) { "المسار خارج مساحة العمل" }
        return f
    }

    private fun relOf(c: Context, f: File): String =
        f.canonicalFile.relativeTo(root(c).canonicalFile).path.ifEmpty { "." }

    fun list(c: Context, path: String): String {
        val d = resolve(c, path)
        require(d.exists()) { "المسار غير موجود: $path" }
        if (d.isFile) return "ملف ${relOf(c, d)} (${d.length()} بايت)"
        val items = d.listFiles().orEmpty().sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        if (items.isEmpty()) return "(مجلد فارغ)"
        return items.joinToString("\n") { if (it.isDirectory) "dir  ${it.name}/" else "file ${it.name}  ${it.length()}B" }
    }

    fun tree(c: Context, path: String, depth: Int, maxEntries: Int = 400): String {
        val start = resolve(c, path)
        require(start.exists()) { "المسار غير موجود: $path" }
        val out = ArrayList<String>()
        fun walk(f: File, level: Int) {
            if (out.size >= maxEntries) return
            for (ch in f.listFiles().orEmpty().sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))) {
                if (out.size >= maxEntries) { out.add("…[اقتُطعت القائمة]"); return }
                if (ch.isDirectory && ch.name in SKIP_DIRS) continue
                out.add("  ".repeat(level) + ch.name + if (ch.isDirectory) "/" else "")
                if (ch.isDirectory && level + 1 < depth) walk(ch, level + 1)
            }
        }
        walk(start, 0)
        return out.joinToString("\n").ifBlank { "(فارغ)" }
    }

    private fun isBinary(f: File): Boolean = f.inputStream().use { s ->
        val buf = ByteArray(2048)
        val n = s.read(buf)
        (0 until maxOf(n, 0)).any { buf[it] == 0.toByte() }
    }

    fun read(c: Context, path: String, startLine: Int, endLine: Int, maxChars: Int): String {
        val f = resolve(c, path)
        require(f.isFile) { "الملف غير موجود: $path" }
        require(!isBinary(f)) { "ملف ثنائي لا يمكن قراءته كنص" }
        val lines = f.readText(Charsets.UTF_8).lines()
        val from = (if (startLine > 0) startLine else 1).coerceAtMost(lines.size.coerceAtLeast(1))
        val to = (if (endLine > 0) endLine else lines.size).coerceAtMost(lines.size)
        var text = lines.subList(from - 1, to.coerceAtLeast(from)).joinToString("\n")
        val cap = maxChars.coerceIn(500, 24_000)
        val truncated = text.length > cap
        if (truncated) text = text.take(cap)
        val shown = if (truncated) "حتى حدّ الحجم" else "$from-$to"
        return "[$path — الأسطر $shown من ${lines.size}${if (truncated) " — اقتُطع؛ اطلب start_line/end_line للمتابعة" else ""}]\n$text"
    }

    fun write(c: Context, path: String, content: String): String {
        require(content.toByteArray(Charsets.UTF_8).size <= MAX_FILE_BYTES) { "الملف أكبر من 1.5MB" }
        val f = resolve(c, path)
        require(f != root(c).canonicalFile && !f.isDirectory) { "المسار مجلد" }
        f.parentFile?.mkdirs()
        f.writeText(content, Charsets.UTF_8)
        return "كُتب ${relOf(c, f)} (${content.length} حرف)"
    }

    /** استبدال نص محدد داخل ملف (أرخص من إعادة كتابة الملف كله). يتطلب تطابقاً حرفياً. */
    fun replace(c: Context, path: String, old: String, new: String, all: Boolean): String {
        require(old.isNotEmpty()) { "old فارغ" }
        val f = resolve(c, path)
        require(f.isFile) { "الملف غير موجود: $path" }
        val text = f.readText(Charsets.UTF_8)
        val count = text.split(old).size - 1
        require(count > 0) { "لم أجد النص المطلوب استبداله حرفياً؛ أعد قراءة الملف بـ fs_read وانسخ النص كما هو" }
        require(count == 1 || all) { "النص يتكرر $count مرة؛ أضف سياقاً أطول أو مرّر all=true" }
        f.writeText(text.replace(old, new), Charsets.UTF_8)
        return "استُبدل $count موضع في ${relOf(c, f)}"
    }

    fun delete(c: Context, path: String): String {
        val f = resolve(c, path)
        require(f != root(c).canonicalFile) { "لا يمكن حذف جذر مساحة العمل" }
        require(f.exists()) { "غير موجود: $path" }
        val ok = f.deleteRecursively()
        return if (ok) "حُذف $path" else "تعذّر حذف $path"
    }

    fun search(c: Context, query: String, path: String, regex: Boolean, max: Int): String {
        require(query.isNotEmpty()) { "query فارغ" }
        val re = if (regex) Regex(query) else Regex(Regex.escape(query), RegexOption.IGNORE_CASE)
        val hits = ArrayList<String>()
        val base = resolve(c, path)
        fun walk(f: File) {
            if (hits.size >= max) return
            if (f.isDirectory) {
                if (f.name in SKIP_DIRS) return
                f.listFiles().orEmpty().sortedBy { it.name }.forEach { walk(it) }
            } else if (f.length() <= MAX_FILE_BYTES && !isBinary(f)) {
                f.useLines(Charsets.UTF_8) { seq ->
                    var n = 0
                    for (line in seq) {
                        n++
                        if (hits.size >= max) break
                        if (re.containsMatchIn(line)) hits.add("${relOf(c, f)}:$n: ${line.trim().take(160)}")
                    }
                }
            }
        }
        walk(base)
        return hits.joinToString("\n").ifBlank { "لا نتائج" }
    }

    /** فك أرشيف zipball من GitHub إلى [dest] مع إسقاط المجلد الأعلى، وحماية من zip-slip وحدود الحجم. */
    fun importZip(c: Context, bytes: ByteArray, dest: String): Int {
        val target = resolve(c, dest)
        target.mkdirs()
        var files = 0
        var total = 0L
        ZipInputStream(bytes.inputStream()).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                val name = e.name.substringAfter('/', "")
                if (name.isEmpty() || e.isDirectory) continue
                require(++files <= MAX_ZIP_FILES) { "المستودع كبير جداً (أكثر من $MAX_ZIP_FILES ملف)" }
                val out = File(target, name).canonicalFile
                require(out.path.startsWith(target.canonicalPath + File.separator)) { "مسار مشبوه داخل الأرشيف" }
                out.parentFile?.mkdirs()
                out.outputStream().use { o ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = zin.read(buf)
                        if (n <= 0) break
                        total += n
                        require(total <= MAX_ZIP_BYTES) { "حجم المستودع بعد الفك كبير جداً" }
                        o.write(buf, 0, n)
                    }
                }
            }
        }
        return files
    }

    /** ملفات مجلد للرفع: مسار نسبي (كما سيظهر في المستودع) ← الملف. يتجاوز مجلدات البناء والملفات الكبيرة. */
    fun collectFiles(c: Context, dir: String): Pair<Map<String, File>, List<String>> {
        val base = resolve(c, dir)
        require(base.isDirectory) { "المجلد غير موجود: $dir" }
        val out = LinkedHashMap<String, File>()
        val skipped = ArrayList<String>()
        fun walk(f: File) {
            for (ch in f.listFiles().orEmpty().sortedBy { it.name }) {
                if (ch.isDirectory) { if (ch.name !in SKIP_DIRS) walk(ch) }
                else if (ch.length() > MAX_FILE_BYTES) skipped.add(ch.relativeTo(base).path + " (كبير)")
                else out[ch.relativeTo(base).path.replace(File.separatorChar, '/')] = ch
            }
        }
        walk(base)
        return out to skipped
    }
}
