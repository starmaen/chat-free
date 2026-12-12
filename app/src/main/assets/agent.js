/*
 * جسر الوكيل — شيم JavaScript يُحقن في الصفحة بعد كل تحميل.
 *
 * الهدف: أن تعرف الصفحة (الوكيل) كيف تتصل بـ GitHub بالرابط والتوكن،
 * وأن تستخدم كل عمليات المستودع عبر window.ChatFreeAgent.
 *
 * قاعدة الأمان: التوكن يُرسَل مرة واحدة إلى الطبقة الأصلية (Kotlin) ويُحفظ
 * على الجهاز فقط. لا تُعيده هذه الواجهة أبداً، ولا يُسجَّل في أي مكان.
 *
 * كل الدوال تُعيد كائناً عادياً: { ok: true, ... } أو { ok: false, error: "..." }
 */
(function () {
  'use strict';

  if (window.ChatFreeAgent && window.ChatFreeAgent.__shim === true) {
    return; // مُحقون مسبقاً في هذه الصفحة
  }

  var native = window.ChatFreeAgent;
  if (!native) {
    return; // الطبقة الأصلية غير متاحة (صفحة خارج التطبيق)
  }

  function parse(raw) {
    if (raw && typeof raw === 'object') return raw;
    try {
      return JSON.parse(String(raw));
    } catch (e) {
      return { ok: false, error: String(raw) };
    }
  }

  function str(v) {
    return v === null || v === undefined ? '' : String(v);
  }

  var api = {
    __shim: true,
    version: '1.0',

    /* ---------- حالة الربط ---------- */
    // { ok, connected, repo, branch, login }
    status: function () {
      try {
        return parse(native.status());
      } catch (e) {
        return { ok: false, error: String(e) };
      }
    },

    /* ---------- الربط: الرابط + التوكن ---------- */
    // repo: "owner/repo" أو "https://github.com/owner/repo"
    // token: ghp_… / github_pat_…
    // يعيد { ok, login, repo } بعد تحقق حقيقي من GitHub (GET /user)
    connect: function (repo, token) {
      try {
        return parse(native.connect(str(repo), str(token)));
      } catch (e) {
        return { ok: false, error: String(e) };
      }
    },

    // يمسح التوكن وحالة التحقق من الجهاز
    disconnect: function () {
      try {
        return parse(native.disconnect());
      } catch (e) {
        return { ok: false, error: String(e) };
      }
    },

    /* ---------- عمليات المستودع ---------- */
    whoami: function () {
      return parse(native.whoami());
    },
    listRepos: function () {
      return parse(native.listRepos());
    },
    listDir: function (path, ref) {
      return parse(native.listDir(str(path), str(ref)));
    },
    readFile: function (path, ref) {
      return parse(native.readFile(str(path), str(ref)));
    },
    writeFile: function (path, content, message, ref) {
      return parse(native.writeFile(str(path), str(content), str(message), str(ref)));
    },
    createBranch: function (name, from) {
      return parse(native.createBranch(str(name), str(from)));
    },
    buildNow: function (ref) {
      return parse(native.buildNow(str(ref)));
    },
    runs: function () {
      return parse(native.runs());
    }
  };

  try {
    window.ChatFreeAgent = api;
  } catch (e) {
    /* لا شيء: الصفحة قد تمنع الكتابة على window */
  }

  try {
    document.dispatchEvent(new Event('chatfree-ready'));
  } catch (e) {
    /* متصفح قديم */
  }
})();
