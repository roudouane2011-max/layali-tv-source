# تقرير: واجهة صفحة البث المباشر (`LiveActivity`)

**الفرع:** `arena/d7b4c1e7-layali-tv-source` · **الهوية:** `version.properties` = 1.137 (138)
**التاريخ:** 2026-12-28 · **المراجعة:** كاملة لمصدر الصفحة وشقيقاتها، **بلا جهاز** (انظر §7)
**الحجم المدروس:** `LiveActivity.java` = 1308 سطرًا · **صفر ملف layout** (الواجهة كلها برمجية) ·
`PlayerActivityLayer1..4` = 3673 سطرًا · `GuideActivity` = 334

---

## 0. ملخّص تنفيذي

صفحة البث المباشر هي **أكثر صفحات التطبيق هندسةً دفاعيًا** وأكثرها **تآكلًا بالقواعد**.
كل علة ميدانية (field defect) سُجّلت في تاريخ المشروع عولجت داخلها — درج تركيز،
سلّم تنقّل، توليف ضغط الأزرار، أجيال إلغاء (`focusGen`/`filterGen`/`chipsGen`)،
قراءة متصفّحة بالتدريج (`PerfPolicy.window*`). هذا واضح في التعليقات وهو جيد فعلًا.

لكن الصفحة نمت بالترقيع على مدى 37 إصدارًا، فنتج عنها أربع عائلات من العلل:

| العائلة | عدد العلل | الأثر |
|---|---|---|
| **انحراف عن قواعد موثّقة في نفس المشروع** | 6 (عمودان للشبكة، regex مضمّن، أرقام شرقية، ألوان خارج `DesignTokens`، `catch` بلا تسجيل، logcat في الإصدار) | هذه أخطر عائلة: المشروع *كتب قاعدته بنفسه* ثم خالفها في الصفحة الأكثر استخدامًا |
| **اتفاقيات منصة Android TV مفقودة** | 3 (مفاتيح GUIDE/CH±/INFO، القفز برقم قناة، عدم تجدد EPG) | المستخدم على التلفاز يفترض أن هذه الأشياء تعمل؛ صمت الصفحة يُقرأ خللًا في الجهاز |
| **عمل ضائع في مسخّن المسار (bind)** | 2 (صندوقا نص لا يُعرضان أبدًا + حساب دليل كامل لهما) | جَانك على أجهزة TV ضعيفة، وطاقة تُحرق في كل تمريرة |
| **صدقة الأرقام/النصوص مع المستخدم** | 4 (عدّادات ≠ شبكة، «● LIVE» إنجليزي في واجهة عربية، تصفية عربية لا تعمل، حالة فراغ بعلاج خاطئ) | تقوض الثقة بالصفحة، ومعظمها سطر إصلاح واحد |

**الحكم الشخصي:** البنية الصح (Model 1: شريط فئات + معاينة كبيرة + شبكة) **صحيحة ومصونة**،
ولا أوصي بإعادة كتابة ولا بتحويلها إلى Compose. أوصي بـ**سبعة إصلاحات صغيرة** (§5)
تُغلق العائلة الأولى والثانية، و**فحصَي بوابة جديدين** يمنعان رجوعها.
العلّة البنيوية الحقيقية الوحيدة: **1308 سطرًا في صنف واحد** بلا أي طبقة عرض نقية
تتحكّم في التسمية/العدّ/الأعمدة — وهذا ما يجعلها تتآكل.

---

## 1. ما هو جيد — ولا يُمسّ

مدروس ومُثبت في الكود، لا مجاملة:

* **توليف الضغط (`pendingGridPos` + `focusGen`) — `:1081-1108`:** الضغط السريع على
  الريموت يخطو من الهدف المعلّق لا من آخر حامل مُعاد استخدامه، وكل محاولة مؤجّلة
  محروسة بجيل ⇒ لا سرقة تركيز عند مغادرة الشبكة. هذا أفضل ما في الصفحة.
* **عدم سرقة التركيز عند إعادة البناء (`notifyGridPreservingFocus` — `:646`):**
  يلتقط موضع التركيز + مرسى أول عنصر ظاهر + إزاحته، ولا يستعيد التركيز إلا إذا كان
  قد سُرق فعلًا. نادر أن يُكتب هذا صح.
* **شريط الفئات لا يفقد مختاره ولا موضع تمريره (`buildChips` — `:795-830`):**
  إعادة البناء الكاملة تحفظ الفئة المختارة والتمرير، ولا تُرجع المشاهد إلى الأعلى.
* **الفلترة والتعداد خارج الخيط الرئيسي، محروسان بالأجيال** (`bg` / `chipsBg`).
* **مستويات تركيز لا تصنع إطارًا أصفر (`installCardFocus` — `:957-982`):** رفع ثلاثي
  بالأبعاد + تظليل ذهبي خفيف بدل «مربّع» — ملتزم بهوية المشروع.
* **`setItemAnimator(null)`** — القرار الصح لشبكة تُعاد تغذيتها بالـ`notifyItemRangeInserted`.
* **دورة حياة موصدة:** `onDestroy` يُلغي كل مؤقّتات `h` ويغلق العاملين، `onStop` يفكّ
  مستمعي الكتالوج، `focusGen++` في `onPause` ⇒ لا خيط ولا تركيز يعمل بعد المغادرة.

أي إصلاح أدناه **يجب ألا يمسّ** هذه السلوكيات؛ بعضها موثّق كعلل ميدانية (v1.109،
2026-12-19، 2026-12-21) ورجوعها أغلى من إصلاحه.

---

## 2. العيوب بالأولوية (كل واحدة مُثبتة بسطر)

### P0-1 · عمودان مختلفان للشبكة، وإعادة ترتيب صامتة عند تغيّر الإعداد

**الدليل:**
`LiveActivity.java:297` — `new GridLayoutManager(this, capabilities(this).tv ? 6 : UiAdaptive.posterColumns(this))`
`UiAdaptive.java:169-172` — TV: `max(6, min(10, (widthDp - 190) / 96))` ⇒ **8 أعمدة على تلفاز 960dp**
`BrowseActivity.java:1077` و`HomeActivityLayer4.java:427` — يستخدمان `posterColumns(this)` بلا استثناء
`LiveActivity.java:189` — `onConfigurationChanged` يضبط `setSpanCount(posterColumns(this))`

**العلة:** صفحة البث وحدها في التطبيق تُثبّت 6 أعمدة على التلفاز، ثم **تنتقل إلى 8**
أول مرة يحدث فيها `onConfigurationChanged` (تبديل دقة، وضع مكتب، تبديل حجم نافذة).
نتيجتان: (أ) الصفحة تبدو أضيق/أكبر من صفحات أخرى في نفس الجهاز؛ (ب) إعادة ترتيب
مفاجئة for the viewer — عدد الصفوف المرئية يتغيّر، وشريط المعاينة وحجم الصفيحة
يُعاد حسابهما (`:311-318`) في منتصف المشاهدة.

**الإصلاح:** حذف الاستثناء — `posterColumns(this)` وحده، وفحص بوابة يمنع عودة أي
`GridLayoutManager` برقم حرفي (تفصيل في §6). لو كان 6 قرارًا مقصودًا للمسافة
البصرية على التلفاز، فالقرار يجب أن يسكن `UiAdaptive.columnsForWidth` وحده.

---

### P0-2 · «● LIVE» نصّ إنجليزي حرفي في واجهة عربية — والترجمة موجودة

**الدليل:** `LiveActivity.java:377` — `Theme.text(this, "\u25CF LIVE", 11, 0xFFFFFFFF, true)`
`app/src/main/res/values/strings.xml:11` — `<string name="hero_live">LIVE</string>`
`app/src/main/res/values-ar/strings.xml:11` — `<string name="hero_live">مباشر</string>`

**العلة:** المشروع يمتلك المفتاح مترجمًا ويستخدمه في الصفحة الرئيسية، وصفحة البث
تكتب الحرف الإنجليزي في الكود. في الإعداد العربي تظهر البطاقة الكبيرة «● LIVE»
باللاتينية وسط نصّ عربي — وهذا **ينتهك تكافؤ `en`/`ar` من عمليّة**: البوابة تفحص
وجود المفتاحين، لكنها لا ترى نصًّا حرفيًا في `.java`.

**الإصلاح:** سطر واحد — `Theme.text(this, "● ", 11, ..., true)` + `getString(R.string.hero_live)`
(أو `A11y`-friendly string واحد: `"● " + getString(R.string.hero_live)`).
ثم فحص بوابة (§6) يمنع حروفًا لاتينية في `Theme.text(...)` داخل `app/src/**/Live*`.

---

### P0-3 · `epgTime` تُخرج أرقامًا شرقية على نظام عربي — والبوابة عمياء عنها

**الدليل:**
```java
// LiveActivity.java:935
return new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(new java.util.Date(ms));
```
تُستدعى من `:493-497` (سطر «القادم» في المعاينة) ومن `:1240` (سطر داخل حساب `epg`الميّت — انظر P1-1).

**العلة:** بقاعدة بوابة «**أرقام غربية دائمًا**» (README الهوية، `gate.sh` check 3)
مبنية على **مسح نص المصدر**، فهي لا ترى وقتًا يُنتَج وقت التشغيل. بـ`Locale.getDefault()`
عربي، `SimpleDateFormat("HH:mm")` يُخرِج `٢٣:٤٥` (U+0660..U+0669) في `docs/TV-NAV-UX-REPORT`
نفسه وفي `SbPairing.java:69-79` اعتراف صريح بأن التطبيق **يحوّل** الأرقام الشرقية إلى
غربية عند الإدخال — أي أن المشروع يعتبرها حالة يجب تجنبها، ثم يولّدها في العرض.

**الإصلاح:** نمط ثابت + `Locale.ROOT` (و`PlayerFormats.java:140-142` يفعل هذا صحّ
بـ`Locale.US`):
```java
private static final java.text.SimpleDateFormat EPG_TIME =
        new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT); // not thread-safe → main thread only
```
وبديل أنظف: `LiveClock.format(ms)` نقيّ + مجموعة `LiveClockTest` (تُحصي أنها لا تُرجع
`٠-٩`). **هذا يستحق فحص بوابة جديدًا** (§6): منع `Locale.getDefault()` داخل أي
`SimpleDateFormat`/`String.format` في `app/src/main/java`.

---

### P0-4 · بحث الصفحة لا يطبّع العربية، بخلاف صفحة البحث

**الدليل:**
```java
// LiveActivity.java:855
if (!q.isEmpty() && !c.lname.contains(q)) continue;
```
`Channel.java:54` — `lname = name.toLowerCase(Locale.ROOT)` (تصغير فقط، بلا تطبيع)
`SearchActivity.java:282` — `static String normalize(String s) { return SearchPolicy.normalize(s); }`
وتُستخدم في `SearchActivity.java:394`

**العلة:** `SearchPolicy.normalize` (نقيّ، داخل البوابة) يتعامل مع الهمزات/الألف/
التاء المربوطة، وصفحة البث تستخدم تصغيرًا خام. المستخدم العربي الذي يكتب `اسد`
يجد `أسود` في صفحة البحث **ولا يجده في صفحة البث**. نفس الشاشة، نفس الحقل بصريًا،
نتيجتان مختلفتان — وهذا من أكثر العيوب إيذاءً للثقة لأنه يبدو عشوائيًا.

**الإصلاح:** تطبيق نفس الدالة على الطرفين في `applyFilter`:
```java
final String qn = SearchPolicy.normalize(q);          // خارج الخيط، مرة واحدة
... if (!qn.isEmpty() && !SearchPolicy.normalize(c.name).contains(qn)) continue;
```
وحتى لا يتحوّل التطبيع إلى كلفة لكل صطر في 100k قناة: إضافة حقل `nname` (مطبَّع)
إلى `Channel` عند البناء بدل استدعائه في الحلقة — وهو المكان الصحيح أصلًا، لأن
`lname` يولّد مرة واحدة في الباني. **اختبار:** `LiveSearchPolicyTest` يثبّت أن
`اسد` يطابق `أسود` وأن `HBO` لا يطابق `hb0`، مع منع انزلاق التطبيع إلى `bind`.

---

### P0-5 · مفاتيح الريموت الرسمية للتلفاز لا تعمل في هذه الصفحة

**الدليل — موجودة في المشغّل (`PlayerActivity.java:505-519`):**
```java
case KeyEvent.KEYCODE_GUIDE:  showGuide();  return true;
case KeyEvent.KEYCODE_CHANNEL_UP:   if ("live".equals(contentModeStr)) { zap(1);  return true; }
case KeyEvent.KEYCODE_CHANNEL_DOWN: if ("live".equals(contentModeStr)) { zap(-1); return true; }
case KeyEvent.KEYCODE_INFO: case KeyEvent.KEYCODE_MENU: toggleHud(); return true;
```
**وفي `LiveActivity.dispatchKeyEvent` (`:990-1064`) لا وجود لأيٍّ منها** (المعالَج:
`DPAD_LEFT/RIGHT/UP/DOWN` فقط). وكذلك لا `KEYCODE_0..9`:
`PlayerFormats.java:145-150` (`zapDigit`) جاهز ومستخدَم في المشغّل فقط.

**العلة:** على Android TV زر **GUIDE** و**CH+/CH−** و**INFO** أزرار نظام يتوقعها
المستخدم؛ صمتها يُقرأ «التطبيق معطّل». والأخطر: **البطاقة تعرض رقم القناة**
(`LiveActivity.java:1265` — `holder.num.setText(String.valueOf(pos + 1))`)
**ولا يمكن استخدام الرقم**: كتابة `12` لا تقفز إلى القناة 12. واجهة تَعِدُ بما لا تفعل.

**الإصلاح (على دفعتين، كلاهما صغير):**
1. `GUIDE` → نفس ما يفعله `showGuide()` في المشغّل (`AppNav` يفتح `GuideActivity:1419`)،
   `INFO` → فتح `DetailActivity`/بطاقة القناة، `CH±` → تحريك التركيز ±1 مع `span`.
2. القفز الرقمي: مكدّس أرقام بمهلة 1200ms عبر `PlayerFormats.zapDigit` +
   `focusGridPos(n-1)`، مع إظهار الرقم المُدخَل في `countText`. القرار النقيّ
   (`LiveZapPolicy.append(digit, nowMs) → {value, expired}`) يدخل كصنف نقيّ + مجموعة،
   لأن مهلة الأرقام وحدها هي الجزء القابل للكسر.

---

### P1-1 · صندوقا نص لا يظهران أبدًا، ومع ذلك يُحسَب دليلهما في كل bind

**الدليل:**
```java
// onCreateViewHolder
:1166  epg.setVisibility(View.GONE);   // EPG lives in the preview strip
:1179  sub.setVisibility(View.GONE);
// onBindViewHolder — epg لا يعود VISIBLE في أي فرع
:1243  holder.epg.setVisibility(View.GONE);   // preview strip owns EPG
:1254  holder.epg.setVisibility(View.GONE);
```
وبينها حساب كامل:
```java
:1233  java.util.List<EpgProgramme> epgList = CatalogEpg.epgFor(c);
:1235  EpgProgramme cur = CatalogEpg.currentProgramme(epgList, nowMs);  // مسح كامل
:1238  EpgProgramme nxt = CatalogEpg.nextProgramme(epgList, nowMs);     // مسح ثانٍ
:1240  et.append(...).append(epgTime(nxt.startMs))...                   // SimpleDateFormat
:1242  holder.epg.setText(et.toString());        // ثم GONE في السطر 1243
:1228  holder.sub.setText((c.group...) + qb + "غير متصل"/"متوقفة");     // 2× getString
```
وكلاهما في `if (cur != null …)` ⇒ يُنفَّذ كلما وُجد دليل (أي في الاشتراكات الجيدة).

**العلة:** لكل بطاقة تظهر على شاشة التلفاز (~48 بطاقة بـ8×6) تُنفَّذ **عمليتا مسح
على قائمة برامج 24-48 ساعة** + تنسيق وقت + بناء نص، لتذهب إلى `TextView` مضبوط على
`GONE` ولا يعود ظاهرًا أبدًا. هذا عمل ضائع 100% في المسار الذي يجب أن يكون أرخص
مسار في التطبيق (recycling). الكلفة الحقيقية ليست السيكلات بل **إطالة bind** أثناء
تمرير سريع على أجهزة 2GB — وهي نفس الفئة من العلل التي عولجت في v1.137
(«تصنيف تلفاز 2GB منخفضًا»).

**الإصلاح:** حذف `sub` و`epg` من `VH` ومن `onCreateViewHolder` كليهما، وكل ما يحسبهما.
الشريط تقدّم البرنامج (`progRow`) **يبقى** — هو وحده ما يظهر (`:1249`). إن أريد
اسم الفئة/المصدر تحت الاسم يومًا، فليُعرض لا أن يُحسب ويُرمى.
**الاختبار:** فحص §6 يمنع وجود `setVisibility(View.GONE)` ثابت في `onCreateViewHolder`
دون`VISIBLE` مقابل في نفس الصنف (كشف آلي بسيط: لا `VISIBLE` على ذلك الحقل).

---

### P1-2 · أنماط regex تُركَّب في كل bind — مخالفة لقاعدة كتبها المشروع بنفسه

**الدليل:**
```java
// LiveActivity.java:1219-1222
String disp = c.name.replaceAll("(?i)\\b(4K|UHD|FHD|HD|SD|HEVC|1080P|720P|ENGLISH|ARABIC|FRANCAIS)\\b", "")
        .replaceAll("\\([^)]*\\)", "")
        .replaceAll("\\s+", " ").trim();
```
وقاعدة المشروع موثّقة في نفس المستودع:
```java
// Channel.java:165
 *  Pattern compiled ONCE: compiling per title (38k scan) was a …
```

**العلة:** `String.replaceAll` يركّب `Pattern` جديدًا في كل استدعاء: ثلاثة أنماط لكل
بطاقة لكل bind. على شبكة 100k قناة مع تمرير مستمر، هذا آلاف تركيب الأنماط في
الثانية — وهو بالضبط ما منعه `Channel.java:165` على مسار الـ38k صطر.
ثالثًا: النمط الأول **يحذف `HD` بعد `FHD`**؟ لا — لكن `\bHD\b` داخل `4K HD` يعمل،
والحذف يترك مسافات زائدة ثم `\\s+` ⇒ ثلاثة اجتيازيات على السلسلة بدل واحدة.
ورابعًا: المنطق (أي كلمات تُحذف من اسم القناة) **قرار هوية**، لا يجب أن يسكن
`onBindViewHolder`.

**الإصلاح:** نقله إلى صنف نقيّ بأنماط ثابتة:
```java
// app/src/main/java/dev/layali/tv/LiveCardPolicy.java  (نقي، بلا import android)
private static final Pattern TAGS   = Pattern.compile("(?i)\\s*\\b(4K|UHD|FHD|HD|SD|HEVC|1080P|720P|ENGLISH|ARABIC|FRANCAIS)\\b");
private static final Pattern PARENS = Pattern.compile("\\([^)]*\\)");
private static final Pattern WS     = Pattern.compile("\\s+");
public static String displayName(String raw) { ... }
public static String numberLabel(int pos)   { return Integer.toString(pos + 1); }
```
+ `test/LiveCardPolicyTest.java` (تحفظ السلوك الحالي حرفيًا bug-for-bug حتى لا تتغيّر
أسماء القنوات بصمت)، وتسجيله في `test/sources.txt` و`test/suites.txt`.
الصفحة تستدعيه مرة واحدة لكل قناة (لا مرتين) وتحفظ النتيجة في `shown` لو لزم.

---

### P1-3 · عدّادات الفئات لا تطابق ما تُظهره الشبكة

**الدليل:**
`buildChips` (`:711-760`) يحسب: `KIND_LIVE` + ليس بالغا محجوبًا + مجموعة غير فارغة —
**ولا يحترم `StoreSettings.hideUnavailable()`**.
`applyFilter` (`:835-856`) يحذف additionally: `hideBad && healthStateFor(url) >= 2`،
والمفضلة/الفئة/البحث.
`StoreSettings.java:61` — `hideUnavailable()` **true افتراضيًا**.

**العلة:** الافتراضي في التطبيق هو «إخفاء غير المتاح»، لذا في كل اشتراك فيه قنوات
ميتة (أي اشتراك واقعي) يقول الشريط الجانبي `أخبار 120` وتُظهر الشبكة `90 قناة`.
رقمان على نفس الشاشة لا يتفقان — والمستخدم يستنتج أن التطبيق يكذب أو أن 30 قناة
«ضيّعت».

**الإصلاح:** حساب العدّاد بنفس predicates التي تستخدمها الشبكة (استخراج
`LiveCardPolicy.matches(c, ctx)` نقيّة تُستخدم في المكانين، والـ`ctx` يحمل
`hideBad/adult/fav/group/q`) — مصدر قرار واحد. **اختبار:** `matches` نفسها تُطعَّم
لمجموعتين إحداهما «الفئة» والأخرى «الشبكة» وتُطالَب بالتطابق.

---

### P1-4 · `catch (Throwable ignored)` بلا تسجيل — ضد سياسة v1.97 المكتوبة

**الدليل:**
```java
// LiveActivity.java:864
} catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
```
والأداة موجودة وموثّقة في نفس المستودع:
```java
// guard/Guard.java:119-126
/** v1.97 catch policy: a best-effort failure that used to vanish in an empty catch is
 *  recorded once per (tag, exception class) per process — visible in diagnostics … */
public static void ignored(String tag, Throwable e)
```

**العلة:** الترتيب حسب «الأحدث» يعتمد `StoreHistory.historyList()`؛ إذا فشل
(قرص تالف/قفل/OOM) تفقد الصفحة ترتيبها **ولا يرى أحد شيئًا أبدًا**. سياسة المشروع
تقول صراحة: أفضل-جهد مسموح، لكن **مرئي**.

**الإصلاح:** `catch (Throwable t) { Guard.ignored("live.recent_rank", t); }` — سطر،
ويظهر في حزمة التشخيص. نفس الإصلاح يُطبَّق على أي `catch (Throwable ignored)` آخر في
الصفحة (§6 يفحصها).

---

### P1-5 · صفر وصولية في صفحة البث، بينما الصفحة الشقيقة تستخدمها

**الدليل:**
`grep -c "A11yLabel\|A11y\." app/src/main/java/dev/layali/tv/LiveActivity.java` = **0**
`BrowseActivity.java:1966-1968` —
`A11y.describe(holder.itemView, A11yLabel.card(...))` (مع تعليق «drops duplicates "Film HD" + …»)
والأداة: `A11y.java:17 describe`, `:28 current`, `:38 announce`, `:50 decorative`.

**العلة:** بطاقة البث تُخبر المستخدم البصري برقم + اسم + شارة جودة + نجمة مفضلة +
لون أحمر عند القطع، **ولا تقول شيئًا لقارئ الشاشة**. ولا `A11y.current(...)` على
القناة قيد المعاينة. الهاتف هو المتضرر الأول (TalkBack).

**الإصلاح:** في `onBindViewHolder` سطر واحد يعيد استخدام نفس ما تفعله Browse:
```java
A11y.describe(holder.itemView, A11yLabel.card(c.name, badge, quality, state));
A11y.current(previewBox, /* on */ true);
```
وأيقونة `● LIVE` تُوسم `A11y.decorative(live)` لأن النص يُقرأ في الوصف.

---

### P1-6 · ألوان وأحجام خارج `DesignTokens`

**الدليل (المقابل من `design/DesignTokens.java`):**

| في الصفحة | القيمة | المقابل الموجود |
|---|---|---|
| `:382` خلفية شارة LIVE | `0xFFE53935` | `DANGER = 0xFFF87171` (:27) |
| `:419` مسار التقدّم | `0xFF2A2519` | **`DIVIDER = 0xFF2A2519` (:28) — نفس الرقم حرفيًا** |
| `:943` تظليل التركيز | `0x33D6A52C` | `GLASS_FOCUS = 0x2ED6A52C` (:31) |
| `:1232` نص «غير متصل» | `0xFFFCA5A5` | لا token — لون حر |
| `:383`, `:944` نصف قطر | `dp(999)`, `dp(14)` | `RADIUS_PILL = 999`, `RADIUS_M = 14` |
| أحجام خط `30/22/16/14/12/11/10` (`:210`, `:377`, `:390`…) | أرقام حرّة | `TYPE_CAPTION 12`, `TYPE_BODY 16`, `TYPE_TITLE 22`, `TYPE_HERO 40` |
| `:202` حشو جانبي `dp(48)` | رقم حرّ | `SAFE_PAD_TV = 48` |

**العلة:** القاعدة المعلنة في README (`design/DesignTokens.java` = «نظام التصميم
الواحد») تسمح لأربعة ألوان فقط عمليًا؛ الصفحة تكتب 6 ألوان/قياسات حرّة.
الأخطر لونان: **الأحمر** (`E53935`) ووردي-أحمر (`FCA5A5`) — لا قرار موثّق في
المشروع عن الأحمر كحالة دلالية (خطر/مباشر)، فإما يُقرَّر `LIVE`/`DANGER` في
`DesignTokens` أو تُحذف.

**الإصلاح:** إضافة `DesignTokens.LIVE = 0xFFE53935` (قرار مالك موثّق بسطر تعليق +
تاريخ) ثم `Theme.LIVE`/`Theme.DANGER`، واستبدال كل حرف لونى في الصفحة بـtoken.
البوابة: **فحص §6** يمنع `0x` ألوانًا في `app/src/main/java/dev/layali/tv/*Activity*.java`
(يسمح بها في `design/DesignTokens.java` وحده) — وهو نفس روح check 2 (ممنوع البنفسجي).

---

### P1-7 · حالة «لا نتائج» تعالج السبب الخطأ

**الدليل:** `:911-916`
```java
stateView.showEmpty(getString(R.string.browse_empty), this::retryCatalog, getCurrentFocus() == null);
```
`values-ar/strings.xml:133` — `browse_empty` = «لا شيء هنا بعد»
`retryCatalog()` = `CatalogSources.refresh(this, "")` ⇒ **سحب كامل لكل المصادر من الشبكة**

**العلة:** الحالة الأكثر شيوعًا للفراغ في هذه الصفحة ليست كتالوجًا فارغًا بل
**تصفية**: فئة بلا نتائج، أو `فضّلته`، أو بحث لا يطابق (وغالبًا لا يطابق بسبب P0-4).
العلاج المعروض للمستخدم هو إعادة تحميل الاشتراك (بطيء، يكلّف بيانات، ولا يحلّ شيئًا)،
والرسالة «لا شيء هنا بعد» ملبسة على وضع «لا توجد قنوات في هذه الفئة».

**الإصلاح:** تمييز الحالة — إن كان `q`/`group`/`fav` فعّالًا: رسالة «لا نتائج لهذا
التصفية» + زر **إلغاء التصفية** (يعيد `curGroup=null; favOnly=false; search.setText("")`)
بدل Retry؛ والاحتفاظ بـRetry فقط عند فراغ الكتالوج فعلًا. مفتاحا `live_empty_filter`
و`live_clear_filter` في `values` و`values-ar` (تكافؤ تام).

---

### P1-8 · دليل البرامج لا يتجدّد: «الآن/القادم» وشريط التقدّم يجمدان

**الدليل:** `grep -n postDelayed app/src/main/java/dev/layali/tv/LiveActivity.java` =
`:247 (220ms فلتر)`, `:443 (300ms معاينة)`, `:540`, `:1107` — **كلها مرتبطة بتفاعل**.
ولا `Runnable` دوري في `onResume`. `GuideActivity` مثله (لا مؤقّت؛ `:269` «Header ticks»
هي علامات المحور الزمني لا تحديث وقت).

**العلة:** المستخدم الذي يفتح صفحة البث ويقرأ الفئات يرى بعد 40 دقيقة نفس
«الآن: فيلم X» وشريط تقدّم عند 15% — والشريط **يبدو حيًا** فيتعلّم منه خطأً.
عند انتهاء البرنامج لا شيء يعيد الحساب حتى يحرّك التركيز.

**الإصلاح:** `liveTicker` واحد: `postDelayed` كل 60s في `onResume`، يُلغى في
`onPause` (وليس `onDestroy`)، يستدعي `bindPreview(shown.get(currentPreviewPos))` فقط،
ويُحرس بـ`focusGen`/`filterGen` الموجودة. لا حاجة لـ`Handler` جديد ولا لـ`AlarmManager`.
على الهاتف يمكن إطالة الدور إلى 120s (شاشة مطفأة = `onPause` أصلًا).

---

### P1-9 · مصدر القناة لا يظهر أبدًا، مع أن القناة تعرفه

**الدليل:** `Channel.sourceName` موجود ويُستخدم للحساب فقط: `:480`
(`disconnectedLabels.contains(c.sourceName)`)، `:844`، `CatalogPublish.java:69`.
ولا `setText` واحد به في كامل `app/src/main/java` (فحصته).

**العلة:** التطبيق يدعم عدة مصادر، وصفحة البث تعرض قنوات من مصادر مختلفة في نفس
الشبكة بلا أي تمييز. عند تعارض اسم قناة في اشتراكين (شائع جدًا في IPTV) لا يعرف
المستخدم أي مصدر سيشغّل، و«غير متصل» التي تظهر لا تقول **أي** مصدر انقطع.

**الإصلاح:** المكان جاهز الآن بعد P1-1 — `sub` الميت يعود حيًا ويعرض
`الفئة · المصدر` (مع `A11yLabel`)، والمصدر يُختصر بـ`CategoryLabels.display`-مثل
دالة اسم مصدر. قرار التنسيق يدخل `LiveCardPolicy.subline(...)` نقيًا.

---

### P2-1 · حقل بحث بذَين من السلوك، وموضع حشو ميّت في `build()`

`LiveActivity.java:214-216` — على TV: `setFocusable(false)` + `setOnClickListener` →
يفتح `SearchActivity`؛ وعلى الهاتف نفس الحقل يكتب ويرشّح محليًا (`:243-247`).
و`:113` يقرأ `getStringExtra("query")` (يرسله `SearchActivity.java:625`) ويملؤه في
حقل لا يستطيع المستخدم كتابته على التلفاز.
كذلك `:227` `bar.addView(search, slp)` ثم `:230` `bar.removeView(search)` — إضافة/إزالة
ميّتان تبقيان قارئًا يحسب أن للـ`slp` أثرًا.

**الإصلاح:** إزالة السطرين المييتين؛ وعلى TV تلميح `search_hint_live` («بحث — افتح
البحث») بدل توحيه بالكتابة؛ وإن أُرسل `query` إلى TV فلترة الصفحة به صامتًا
**و**إظهار نصّه في `countText` («نتائج بحثك عن…»).

---

### P2-2 · سقف صفيحة ثابت + عتبة 2dp ⇒ إعادة تغذية كاملة للشبكة عند أي تغيّر ارتفاع

`LiveActivity.java:309-318` — `Math.min(96, FocusDirectionPolicy.livePlateHeightDp(availDp))`،
ثم `if (Math.abs(plate - adapter.plateDp) >= 2) { adapter.plateDp = plate; notifyGridPreservingFocus(); }`
`notifyGridPreservingFocus` = `notifyDataSetChanged()` ⇒ إعادة bind لكل البطاقات.

**العلة:** `addOnLayoutChangeListener` يطلق عند **كل** تغيّر في مقياس/قياس — مع
P0-1 (تبدّل الأعمدة) وP1-8 (لا شيء) يمكن أن تدخل في حلقة: layout → plate ≠ →
notifyDataSetChanged → layout → plate ≠. السقف `96` رقم حرّ (لا token ولا policy).

**الإصلاح:** حساب الصفيحة من `LiveGridPolicy.plateDp(availDp, span)` نقيّة (مع سقوف
من `DesignTokens.SPACE_*`)، وسلسلة تغيير واحدة: تُحدَّث `plateDp` وتُعاد التغذية **فقط**
إذا تغيّر ≥ 4dp، مع `if (isLayoutFrozen) return;` أثناء `notifyGridPreservingFocus`.

---

### P2-3 · شريط جانبي بعرض ثابت يقطع العدد الملحق بالنص

`:754` و`:801` — `addChip(getString(R.string.chip_all), null, false, total)` ثم
`Theme.pill(this, label + "   " + count, false)`، والعرض `dp(230)` ثابت (`:267`)،
و`setEllipsize(END)` (`:804`).

**العلة:** العدد جزء من نفس السلسلة، فإن طالت الفئة العربية («أفلام أجنبية 2024…»)
حُذف **العدد** آخرًا — أي أن المعلومة الكمية تُقطع أولًا.

**الإصلاح:** pill من عنصرين (اسم بوزن + TextView عدّ صغير ثابت العرض `A11y.decorative`)،
أو `count` بعد الاسم مع `maxEms` للاسم. ويصير العدّ مطابقًا للشبكة بفضل P1-3.

---

## 3. لا يُحسب عللًا (قرارات مقصودة، لا تُلمس)

* **غياب Material/CardView:** الهوية صريحة (أسود/ذهبي، لا بطاقات، لا زجاج)؛
  `previewBox.setBackground(null)` (`:360`) قرار موثّق.
* **الواجهة برمجية بلا XML:** القرار الموثّق في `docs/ARCHITECTURE.md`
  (Compose لصفحة الإعدادات فقط، وتراجع تدريجي)؛ لا أوصي بتغييره لهذه الصفحة.
* **البحث المحلي + `SearchActivity` منفصل:** منطقي (الأول تصفية فورية للعرض،
  الثاني بحث عبر الأفلام/المسلسلات). المشكلة في **الازدواج اللغوي** (P0-4) لا في الفصل.
* **`window` المتدرّج (`PerfPolicy.windowCovering`) بلا `DiffUtil`:** مقصود —
  الصفحة تتحمّل `notifyItemRangeInserted` بدل حساب فرق على 100k صطر.
* **شريط معاينة كبير على التلفاز:** «Model 1» المعتمد من المالك (2026-12-21).
* **اللمس المزدوج على الهاتف** (`PhonePolicy.liveTap`) — قرار موثّق ومغطّى باختبار.

---

## 4. الأثر المقدَّر على المستخدم

| العلة | كم يلمسها مستخدم يوميًا؟ |
|---|---|
| P0-5 (لا قفز برقم + GUIDE صامت) | كل مستخدم تلفاز، كل جلسة |
| P1-3 (عدّاد ≠ شبكة) | كل اشتراك فيه قناة ميتة = كل الاشتراكات الواقعية |
| P0-4 (بحث عربي) | كل مستخدم عربي يكتب حرفًا مهموزًا |
| P0-3 (أرقام شرقية) | كل جهاز عربي يضبط نظامه على `ar` |
| P0-2 («● LIVE») | كل جلسة، كل لغة عربية |
| P1-8 (EPG جامد) | كل من يقرأ «القادم» — أي نصف المستخدمين |
| P1-1/P1-2 (عمل ضائع) | غير مرئي، لكنه يطيل bind على أجهزة 2GB (الفئة المستهدفة) |

---

## 5. خطة الإصلاح على دفعات (كل دفعة commit مستقل + أخضر في البوابة)

**دفعة A — سطور قليلة، أثر مباشر (لا تحتاج صنفًا جديدًا):**
1. `posterColumns(this)` بدل `tv ? 6 : …` (`:297`).
2. `R.string.hero_live` بدل `"● LIVE"` (`:377`).
3. `SimpleDateFormat` ثابت + `Locale.ROOT` (`:935`).
4. `Guard.ignored("live.recent_rank", t)` (`:864`).
5. حذف `sub`/`epg` وحسابهما من `VH`/`onBind` (P1-1) + حذف الكود الميّت في `build()`
   (`:227`, `:230`).
6. استبدال الأحرف اللونية/القياسية بـtokens + `DesignTokens.LIVE` (P1-6).

**دفعة B — قرار نقيّ + مجموعات (هذا النمط هو ما يوقف التآكل):**
7. `LiveCardPolicy.java` (نقي: `displayName`, `subline`, `matches(ctx)`, `chipCount`) +
   `test/LiveCardPolicyTest.java` يحفظ السلوك الحالي bug-for-bug →
   `test/sources.txt` + `test/suites.txt`.
8. `LiveGridPolicy.java` (نقي: `span(widthDp, tv)`, `plateDp(availDp, span)`,
   `rowsVisible(availDp, plateDp)`) + مجموعة.
9. تطبيع البحث عبر `SearchPolicy.normalize` + `hname` في `Channel` (P0-4) +
   `LiveSearchPolicyTest`.

**دفعة C — تفاعل التلفاز:**
10. مفاتيح `GUIDE`/`INFO`/`CH±` في `dispatchKeyEvent` بنفس دلالة المشغّل.
11. `LiveZapPolicy` (نقي) + مكدّس أرقام بمهلة + عرض الرقم في `countText`.
12. `liveTicker` كل 60s محروس بالأجيال، يعمل في `onResume` ويُلغى في `onPause`.
13. حالة فراغ للتصفية + زر «إلغاء التصفية» (مفتاحان en/ar).
14. `A11y.describe` + `A11y.current` + `A11y.decorative` على البطاقة والمعاينة.

**لا تفعل في هذه الدفعات:** لا تحويل إلى Compose، لا `DiffUtil`، لا إعادة هيكلة
`AppNav`/`LayaliActivity`، لا لمس `pendingGridPos`/`focusGen` (هي الحصن).

---

## 6. فحوص بوابة تمنع الرجوع (فشل مغلق، بكلفة منخفضة)

`tools/gate.sh` الآن 10 فحوص. أضيف ثلاثة تفيد **كل** الصفحات، لا البث وحده:

* **check 11 — لا أرقام شرقية وقت التشغيل:** يفشل على `Locale.getDefault()` داخل
  `SimpleDateFormat(`/`String.format(` في `app/src/main/java`. السبب: check 3
  الحالي يمسح نص المصدر فقط، لذا كان `LiveActivity:935` يمرّ تحت أنف البوابة.
* **check 12 — لا ألوان `0x` خارج `design/DesignTokens.java`:** يفشل على
  `0xFF??????` في `*Activity*.java`/`*Adapter*` (قائمة استثناء صريحة قصيرة)،
  بنفس روح check 2.
* **check 13 — لا `GridLayoutManager(..., <رقم>)`:** يجب أن يمرّ عدد الأعمدة عبر
  `UiAdaptive.posterColumns`/`LiveGridPolicy`؛ و**لا `android.util.Log.` خارج
  `guard/Guard.java`** (يلتقط `AppNav.java:1413` و`MiniHeroView.java:217` الآن).

وبما أن البوابة لا ترى بكسلات: إضافة Robolectric واحد في `app/src/test`
(`LiveSurfaceTest`) يثبت أن عدد الأعمدة على عرض 960dp = `posterColumns` وأن
`count_channels` == عدد عناصر المحققة في نفس السياق — وهذا آخر ما يسدّ P0-1 وP1-3.

---

## 7. ما لم أستطع التحقق منه (حدّ هذا التقرير)

* **لا جهاز، لا بناء، لا بكسل:** كل ما سبق قراءةُ كود موثّقة بسطر. لا أعرف كيف
  تبدو الصفحة على تلفاز 1080p فعليًا، ولا هل 6 أعمدة كانت قرارًا بصريًا للمالك
  (حينها P0-1 يصبح «وثّق القرار في `UiAdaptive`» لا «غلط»).
* **لا قياس:** كلفة `bind` في P1-1/P1-2 محسوبة من عدد العمليات لا من systrace؛
  أمررها تحتاج `adb shell am trace` على الجهاز.
* **`UiAdaptive.posterColumns` تُقرأ من `screenWidthDp`:** لم أختبر قيمته على
  أجهزة فعلية، فقد يكون 960dp على تلفاز 1080p/55" عند كثافة معينة لا أخرى.
* **لم أفتح `GuideActivity`/`DetailActivity` بعُمق**؛ ادعاء «INFO يجب أن يفتح
  بطاقة القناة» مبني على `PlayerActivity:516-518` (`toggleHud`) وقد يفضل المالك
  فتح الدليل.
* **الصفحة لا تُختبر إطلاقًا اليوم** (`import android.*` ⇒ خارج `test/`)، لذا لا
  يوجد أي أساس آلي أتحقق به قبل/بعد؛ لهذا أصرّ على دفعات §5 مع الفحوص §6.

---

## 8. ما نُفِّذ من الخطة (2026-12-28، نفس اليوم)

التنفيذ صار على هذا الفرع (§5 كانت «خطة»؛ هذا سجلّ ما وقع فعليًا، وما انحرف
عنها ولماذا). لا شيء هنا يدّعي سلوكًا على جهاز: ما يُدَّعى هو ما يقرأه
`grep`/الفحوص، وكل ما عدا ذلك مذكور في §9.

### 8.1 أصناف نقية أُضيفت (ودخلت البوابة)

| الصنف | ما يملك | مجموعته |
|---|---|---|
| `LiveCardPolicy` | اسم البطاقة (أنماط مُجمَّعة مرة)، المرشِّح الواحد للعدّ والشبكة، صيغة الاستعلام، سطر «الفئة · المصدر · الجودة · الحالة» | `test/LiveCardPolicyTest.java` |
| `LiveGridPolicy` | سقف الصفيحة (56–96dp)، عتبة إعادة التغذية (4dp)، عرض الشريط الجانبي، عدد الأعمدة بعد طرح الشريط | `test/LiveGridPolicyTest.java` |
| `GridColumnsPolicy` | **قاعدة الأعمدة الوحيدة** (استخراج من `UiAdaptive` الذي يستورد Android فلا تُترجم في البوابة — هذا هو السبب الجذري الذي سمح بـ`GridLayoutManager(this, 6)`) | تُختبَر عبر `LiveGridPolicyTest` |

`UiAdaptive.columnsForWidth` و`PlatformCapabilities.posterColumns` صارا
يُحيلان إلى `GridColumnsPolicy` بدل تكرار الصيغة؛ القيم لم تتغيّر.
القوائم الآن: **94 صنفًا / 69 مجموعة / 69 ملف اختبار** (عدًّا آليًا من
`test/sources.txt`، `test/suites.txt`، `ls test/*.java`).

### 8.2 جدول العلل بعد التنفيذ

| العلة | الحالة | ما تم فعلًا |
|---|---|---|
| P0-1 | **مُصلَحة (بانحراف محسوب)** | `liveColumns(screenWidthDp, tv)` = قاعدة `GridColumnsPolicy` على العرض المتبقي بعد الشريط. على تلفاز 960dp النتيجة **6 كما هي اليوم** (لا تتغيّر مسافة المالك المُصدَّق عليها)، وعلى 1280dp تصير 8 بدل 6. `onConfigurationChanged` صار يستخدم نفس الدالة بدل `posterColumns()` المختلفة |
| P0-2 | **مُصلَحة** | `"● " + getString(R.string.hero_live)`؛ ولم يبقَ النص أبيض مخلوعًا عشوائيًا بل `Theme.ON_LIVE` |
| P0-3 | **مُصلَحة على مستوى التطبيق كله** | كانت أوسع مما رصد التقرير: `PlayerFormats.timeFmt` نفسه كان `Locale.getDefault()`، فكل من `AccountActivity` (سطران) و`DetailActivity` (سطر + `String.format` مرتان) و`GuideActivity` و`HealthActivity` و`SourcesActivity` و`LiveActivity` يُخرج أرقامًا هندية شرقية على جهاز عربي. المُصلِح: `PlayerFormats.timeFmt/dateFmt` بمثبّتَين على `Locale.US`، وكل المواقع تستدعيهما. لم يبقَ `Locale.getDefault()` داخل أي استدعاء تنسيق (فحص بوابة 11 الآن يمنع ذلك) |
| P0-4 | **مُصلَحة** | `Channel.nname()` (تطبيع كسول بخزانة، على مثال `cleanTitleCache`)؛ `SearchPolicy.normalize` لم يعد يجمّع نمطًا لكل اتصال؛ الشبكة والعدّ يسألان `LiveCardPolicy` نفسه |
| P0-5 | **مُصلَحة (بانحراف)** | لم يُخترع `LiveZapPolicy` — كان سيكرّر `ZapPolicy` الموجود والمختبَر. الشبكة تستخدم `ZapPolicy` + نفس نصّي `zap_number`/`zap_missing` عند اللاعب، بنفس الإحساس. أُضيفت مفاتيح `GUIDE` (الدليل)، `INFO` (الدليل)، `MENU` (مفضلة + تحديث العدّ)، `CH±` (تنقّل بين البطاقات)، الأرقام (١→١٢ بالتتابع،ENTER للإسقاط، DEL/تنقّل للإلغاء) |
| P1-1 | **مُصلَحة بالحذف** | `sub` و`epg` خرجا من `VH` ومن `onCreateViewHolder`؛ لم يعد لكل بطاقة مسحان EPG ولا تنسيق وقت. `progRow` بقي (هو المرئي فعلًا) وتحويله صار يعيد استخدام `LayoutParams` الحالية بدل تخصيص كائنَين في كل bind |
| P1-2 | **مُصلَحة** | الأنماط الثلاثة ثابتة في `LiveCardPolicy`؛ الرقم عبر `numberLabel(pos)` |
| P1-3 | **مُصلَحة** | عدّ الفئات يمرّ بـ`matchesForCount` الذي يستدي نفس `matches` مع `hideUnavailable` وحُكم البالغين وحالة الموت |
| P1-4 | **مُصلَحة** | `Guard.ignored("live.recent_rank", t)` بدل الابتلاع الصامت |
| P1-5 | **مُصلَحة جزئيًا** | `A11y.describe` على البطاقة بـ`A11yLabel.card(...)`، `A11y.current` على شريط المعاينة، `A11y.decorative` على شارة «مباشر»، و`contentDescription` لحقل البحث على التلفاز. لم يُختبر بأي قارئ شاشة |
| P1-6 | **مُصلَحة (بانحراف)** | القيم استُخرجت إلى رموز **بنفس القيم**: `DesignTokens.LIVE/ON_LIVE/MUTED_ALERT/GLASS_FOCUS_CARD` (+ `Theme` مرادفات، و`RADIUS_M/RADIUS_PILL`). اللون زُهيد الرمادي في `0x33D6A52C` **لم** يُدمج في `GLASS_FOCUS` (`0x2E…`) — فرق 5 من 255 في الشفافية على تركيز أقرّه المالك، وهذا قرار عين. الفحوص 12 يمنع إعادة كتابة الحروف الرقمية للألوان التي لها رمز |
| P1-7 | **مُصلَحة** | overload جديد في `ScreenStateView.showEmpty(text, actionLabel, onRetry, focusRetry)`؛ عند تصفية/بحث تُعرض `live_empty_filter` مع زر `live_clear_filter` يستدعي `clearFilters()` (لا إعادة تنزيل) |
| P1-8 | **مُصلَحة** | `liveTicker` واحد: `GuidePolicy.nextRefreshMs` يختار الدقيقة عادةً ويلصق اليقظة بعد نهاية البرنامج حين يقترب؛ يبدأ في `onResume` ويلغى في `onPause`/`onDestroy` عبر `cancelDelayed` |
| P1-9 | **مُصلَحة في المعاينة لا في البطاقة** | `sourceName` صار يظهر في سطر المعاينة عبر `LiveCardPolicy.subline`، ويُحجب إذا كان مصدر واحد فقط (`liveSourceCount` يُحسب مرة في كل تمرير تصفية، لا لكل bind). لم تُبعث `sub` لأن P1-1 قررت حذفها: خطآن أفضل من تعارضهما |
| P2-1 | **مُصلَحة** | أُزيل `addView`/`removeView` الميّت مع `slp`؛ وعلى التلفاز صار الحقل يحمل نص `live_search_open` (و`contentDescription`) بدل إيحاء أنه محرِّر |
| P2-2 | **مُصلَحة** | `LiveGridPolicy.plateDp` + `shouldReplate` (4dp) بدل `Math.min(96,…)` و`>= 2` |
| تشخيص (جديد، الفحص 14) | **مُصلَح** | `AppNav:1422` و`MiniHeroView:217` كانا
  يكتبان `android.util.Log` مباشرةً — أي أن أثر الضغط على تبويب ومحاولة تحميل
  الخلفية كانا يضيعان في logcat ولا يريان في `report()`. صارا `Guard.crumb`،
  ولم يبقَ استدعاء `Log.[dweiv]` واحد خارج `guard/` (عدّه صفر) |
| P2-3 | **مُصلَحة بانحراف** | الشريط الجانبي صار `sidebarDp(screenWidthDp, tv)` (230dp على 960dp كما هو، 160 كحدّ أدنى). أما «حبّة من عنصرين» فلم تُنفَّذ: `Theme.pill` يحمل تأثير تركيز المالك و`setPillActive` يعيد تنسيق نفس الـ`TextView`، فتحويله إلى حاوية كان سيُفقد البطاقة سلوك v1.109. البديل: `TruncateAt.MIDDLE` + مسافة واحدة بدل ثلاث — العدد لا يُقطع أولًا أبدًا، والنص الطويل يُقطع من وسطه |

### 8.3 انحرافان عن §6 يجب أن يُقالا بصوت عالٍ

* **الفحص 12 ليس «كل `0x` خارج `design/`»**: في الشجرة 131 حرفًا لونيًا خارج
  `design/` من قبل هذه المراجعة. فحصٌ يشملها كان سيُغلق البوابة على الماضي بدل
  أن يمنع المستقبل، فحُدِّد بثلاثة ألوان صار لها رمز (`LIVE`، `MUTED_ALERT`،
  `DIVIDER`) ورُفعت المخالفات العشر القائمة فيها. الباقي عمل مُرحَّل يُقاس بالعين.
* **الفحص 13 لم يُبقِ على «`android.util.Log`» مدمجًا معه** كما اقترحت §6، بل صار
  فحصًا مستقلًا برقم 14، لأن دمج شيئين في فحص واحد يجعل رسالة الفشل كاذبة.

### 8.4 ما لم يتغيّر (عمدًا)

§3 بقي كما هو: لا `res/layout*`، لا Material، فصل بحث الصفحة عن `SearchActivity`،
تدرّج `PerfPolicy.window*` بلا DiffUtil، Model 1 لشريط المعاينة، و`PhonePolicy.liveTap`.
كذلك لم يلمس شيء `pendingGridPos`/`focusGen`/`notifyGridPreservingFocus`/احتفاظ
البطاقة المحددة، ولم تُضف أي إطار أو مربّع أصفر حول العنصر المحدد.

---

## 9. ما تبقى على المالك (ولا يُدَّعى إنه تم)

1. **`bash tools/run-tests.sh`**: الفحوص 11–13 لا تُغني عن ترجمة المجموعتين
   الجديدتين. في صندوق المراجعة لا `javac` (تجربة موثّقة في §7)، فكل ما سبق
   «قراءة كود + فحوص نصية» لا «اختبار أخضر».
2. **قرار العين**: هل 6 أعمدة على 960dp ما تريده؟ هل 230dp للشريط ما يكفي بعد
   `TruncateAt.MIDDLE`؟ هل دمج `GLASS_FOCUS_CARD` في `GLASS_FOCUS` مرغوب؟
   هذه أربعة أسطر تُعدَّل إن قيل «نعم/لا»، ولا تُحسم بلا شاشة.
3. **قارئ شاشة**: `A11y.describe` مُضاف لكن لم يُسمع. المطلوب تمريرة
   TalkBack على البطاقة والشريط الجانبي وحقل البحث.
4. **رفع الهوية (1.137 → …)**: 13 ملفًا تختبر النص الثابت للهوية
   (`grep -rl "1\.13\|138" test/*.java`)؛ قرار المالك مع طقس الرفع.
5. **مقياس حقيقي**: P1-1/P1-2 وفّر عمليات لكل بطاقة، لكن كلفته الفعلية تحتاج
   `adb shell am trace` على جهاز.
6. **أحجام الخطوط الحرة** (11/12/15/16/18/21/22/30dp في `build()` و`onCreateViewHolder`)
   لم تُحوَّل إلى `TYPE_*`: تحويلها يغيّر المقياس البصري لصفحة أقرّها المالك،
   وهذا عمل «عين» لا عمل «grep».
