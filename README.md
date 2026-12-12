# Chat Free

تطبيق أندرويد مستقل يغلّف صفحة الشات المجاني:
**https://www.toolxz.com/chat**

## ما يفعله التطبيق
- يفتح الصفحة مباشرة بملء الشاشة داخل التطبيق (WebView) بلا شريط عنوان.
- JavaScript وDOM Storage وملفات تعريف الارتباط مفعّلة ليعمل الشات والجلسة كما في المتصفح.
- دعم رفع الملفات من الجهاز (`onShowFileChooser`) وإذن الميكروفون/الكاميرا للصفحة.
- زر الرجوع يتنقل داخل الصفحة أولاً ثم يخرج من التطبيق.
- الروابط الخارجية تُفتح في المتصفح، وروابط `toolxz.com` تبقى داخل التطبيق.

## الإعدادات البدائية (ترس ناعم أعلى اليمين)
لا يوجد أي زر GitHub على الواجهة الرئيسية. الترس يفتح شاشة إعدادات بدائية فيها:
- **رابط المستودع** (يقبل `owner/repo` أو `https://github.com/owner/repo`).
- **التوكن** (`ghp_…` أو `github_pat_…`).
- **الفرع** (افتراضي `main`).
- زر **ربط**: يجري تحققاً حقيقياً عبر `GET /user` ثم يحفظ الرابط والتوكن واسم المستخدم على الجهاز.
- زر **قطع الربط**: يمسح التوكن واسم المستخدم.

## جسر الوكيل (كيف يعرف الوكيل الدخول)
بعد كل تحميل للصفحة يُحقن `app/src/main/assets/agent.js` فيتعرف الوكيل على `window.ChatFreeAgent`:

```js
// حالة الربط
ChatFreeAgent.status();   // { ok, connected, repo, branch, login }

// الربط بالرابط والتوكن (تحقق حقيقي ثم حفظ محلي)
ChatFreeAgent.connect('https://github.com/owner/repo', 'ghp_xxx');
// → { ok: true, connected: true, login: 'owner', repo: 'owner/repo', branch: 'main' }

// قطع الربط
ChatFreeAgent.disconnect();

// عمليات المستودع بعد الربط
ChatFreeAgent.whoami();
ChatFreeAgent.listRepos();
ChatFreeAgent.listDir('app/src', 'main');
ChatFreeAgent.readFile('README.md', 'main');
ChatFreeAgent.writeFile('README.md', 'محتوى', 'رسالة الالتزام', 'main');
ChatFreeAgent.createBranch('feature/x', 'main');
ChatFreeAgent.buildNow('main');
ChatFreeAgent.runs();
```

كل الدوال تُعيد كائناً: `{ ok: true, ... }` أو `{ ok: false, error: "..." }`.
يُطلق حدث `chatfree-ready` على `document` بعد الحقن.

## الأمان
- التوكن يُحفظ في `SharedPreferences` الخاصة بالتطبيق فقط.
- التوكن **لا يُعاد** إلى JavaScript ولا يُسجَّل في أي سجل؛ الطبقة الأصلية تستخدمه في ترويسة `Authorization` فقط.
- «متصل» تعني: توكن محفوظ **و** تحقق ناجح سابق (اسم مستخدم محفوظ) — لا حالة اتصال كاذبة.

## البناء
1. تبويب **Actions** ← **Build APK** (يعمل تلقائياً مع كل push أو يدوياً Run workflow).
2. بعد انتهاء التشغيلة: **Artifacts** ← `ChatFree-debug-apk`.
3. ثبّت الـ APK على الجهاز (يحتاج السماح بالتثبيت من مصادر غير معروفة).

## البنية
- `app/src/main/java/com/star/chatfree/MainActivity.kt` — الغلاف الأصلي (WebView) + الجسر `ChatFreeAgent`.
- `app/src/main/java/com/star/chatfree/SettingsActivity.kt` — الإعدادات البدائية (رابط + توكن + ربط).
- `app/src/main/java/com/star/chatfree/AppSettings.kt` — التخزين المحلي وحالة الربط.
- `app/src/main/java/com/star/chatfree/GitHubClient.kt` — عميل GitHub REST بلا اعتماديات خارجية.
- `app/src/main/assets/agent.js` — شيم الوكيل المحقون في الصفحة.
- `app/src/main/AndroidManifest.xml` — الأذونات (إنترنت، ميكروفون) والإعدادات.
- `.github/workflows/build.yml` — بناء APK تلقائياً ورفعه كمخرج.

## ملاحظة صدق تقني
التطبيق غلاف أصلي حول الموقع؛ محتوى الشات وخدماته مملوكة لـ toolxz.com ويتطلب اتصالاً بالإنترنت. أي تغيير في سياسات الموقع أو توفره يؤثر على عمل التطبيق. الجسر يعمل فقط داخل التطبيق (الصفحة في متصفح عادي لا ترى `ChatFreeAgent`).
