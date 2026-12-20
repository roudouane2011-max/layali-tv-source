# تدقيق التنقّل والتركيز — Layali TV v1.92 / code 93

التاريخ: 2026-12-19. النوع: تدقيق قراءة كود فقط. لا بناء، لا تعديل على المصدر، لا اختبارات مشغّلة.
النطاق: طبقات استقبال أزرار الريموت، حركة التركيز، التمرير، استعادة التركيز.

## 0) الخلاصة

- توجد **أربع طبقات** تستقبل نفس الزر بالترتيب: `AppNav.TopBarCallback` ← `Home/Live/Browse.dispatchKeyEvent` ← `LayaliActivity.dispatchKeyEvent` ← النظام (FocusFinder).
- ثلاث سياسات أزرار منفصلة: `FocusDirectionPolicy` (Home/Live)، `BrowseFocusPolicy` (Browse)، `NavPolicy` (Core + AppNav).
- Home وLive وBrowse تحفظ "هدفًا معلّقًا" (`pendingGridPos`) وتعيد المحاولة بعدة تأخيرات مع حارس جيل (`focusGen`). **النواة في `LayaliActivity` لا تفعل ذلك**: محاولة واحدة بعد 120ms بلا حارس.
- أثناء "الهبوط المعلّق" يكون التركيز `null` مؤقتًا. في تلك اللحظة:
  - `AppNav.handleTopBarKey` (سطر 952) و`LayaliActivity.routeNavKey` (سطر 298) يخرجان بـ `false`.
  - مؤقّت `resetSurface("resume-late", true)` في 1500ms يعيد التركيز إلى `rememberedFocusKey`، وهو **البطاقة السابقة** لأن الذاكرة تُسجَّل والتركيز `null`.
- هذه هي الفجوة بين "اختبارات خضراء" و"شاشة تخذل": الاختبارات تختبر الجداول النقية (`NavPolicyTest` وغيرها)، ولا تختبر تتابع الطبقات ولا توقيت الهبوط.

## 1) كيف يعمل المسار حاليًا

```
زر الريموت
  └─ AppNav.TopBarCallback.dispatchKeyEvent        (AppNav.java:848)
       ├─ Home/Browse/Account ladders (tryReturnToHero, tryEnterHero, ...)
       ├─ handleTopBarKey → NavPolicy.transition      (AppNav.java:946)
       └─ original.dispatchKeyEvent
            └─ Home/Browse/Live.dispatchKeyEvent      (سطر ~1506 / ~407 / ~904)
                 └─ LayaliActivity.dispatchKeyEvent    (LayaliActivity.java:417)
                      ├─ routeNavKey → NavPolicy      (LayaliActivity.java:283)
                      └─ super.dispatchKeyEvent → FocusFinder (النظام)
```

الملاحظة: `LayaliActivity` يعلّق في تعليقه أن "لا يوجد معالج ثانٍ منافس"، لكن عمليًا توجد ثلاثة معالجات للشبكة: Home/Live/Browse ثم `routeNavKey`.

---

## 2) النتائج مرتّبة بالأثر

### F1 — استعادة التركيز في النواة: محاولة واحدة بلا حارس (سبب القفز عند الضغط السريع)

الملف: `app/src/main/java/dev/layali/tv/LayaliActivity.java:384-395` (`focusAdapterPosition`).

الكود الخاطئ:
```java
private void focusAdapterPosition(final RecyclerView rv, final int target) {
    RecyclerView.ViewHolder tvh = rv.findViewHolderForAdapterPosition(target);
    if (tvh != null) { tvh.itemView.requestFocus(); return; }
    rv.scrollToPosition(target);
    rv.postDelayed(() -> {
        RecyclerView.ViewHolder h2 = rv.findViewHolderForAdapterPosition(target);
        if (h2 != null) h2.itemView.requestFocus();
    }, 120);
}
```
المشاكل:
1. نتيجة `requestFocus()` مُهمَلة، والدالة `routeNavKey` تُعيد `r.consume = true` دائمًا. إذا فشل الطلب يبقى التركيز على البطاقة القديمة أو يصبح `null`، والزر قد استُهلك.
2. الحارس الوحيد هو 120ms. إذا لم يُربَط العنصر بعد (شبكة بطيئة أو إعادة بناء) **لا شيء يحدث**.
3. لا يوجد "هدف معلّق": الضغطة التالية تقرأ `pos` القديم من `getCurrentFocus()` أو ترجع `false` عند `focused == null` (سطر 298). النتيجة: خطوة للأمام ثم رجوع، أو خروج إلى الشريط العلوي.

الكود الصحيح (نفس نموذج Home/Live/Browse، موحّد في النواة):
```java
private int pendingNavPos = -1;
private int navGen;

private void focusAdapterPosition(final RecyclerView rv, final int target) {
    focusAdapterPosition(rv, target, 0);
}

private void focusAdapterPosition(final RecyclerView rv, final int target, final int attempt) {
    if (rv == null || rv.getAdapter() == null
            || target < 0 || target >= rv.getAdapter().getItemCount()) return;
    pendingNavPos = target;
    final int gen = ++navGen;
    RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(target);
    if (vh != null && vh.itemView.requestFocus()) {
        if (pendingNavPos == target) pendingNavPos = -1;
        return;
    }
    if (attempt == 0) rv.scrollToPosition(target);
    if (attempt >= 12) { pendingNavPos = -1; return; }
    rv.postDelayed(() -> {
        if (gen == navGen && pendingNavPos == target)
            focusAdapterPosition(rv, target, attempt + 1);
    }, attempt < 4 ? 50 : 150);
}
```
ويجب أن يقرأ `routeNavKey` الأساس من `pendingNavPos` عندما يكون `>= 0`، مثل `HomeActivity` (سطر ~1370) و`LiveActivity` (سطر 1000).

### F2 — مؤقّت 1500ms يسرق التركيز أثناء الهبوط المعلّق (سبب قفز التمرير/حلقة التركيز)

الملفات: `LayaliActivity.java:248-253`، `LayaliActivity.java:145-180`، `LayaliActivity.java:217-226`.

الكود الخاطئ:
```java
h.postDelayed(() -> {
    if (resumed && !isFinishing()) resetSurface("resume-settled", true);
}, 350L);
h.postDelayed(() -> {
    if (resumed && !isFinishing()) resetSurface("resume-late", true);
}, 1500L);
```
التسلسل:
1. المستخدم يضغط زر شبكة. `scrollToPosition` يحذف حامل العرض الحالي، فيصبح `getCurrentFocus()` مساويًا `null` حتى الربط التالي.
2. `TopBarCallback` يسجّل `rememberFocus(landed)` بعد `ACTION_DOWN`؛ لكن `landed` هنا `null` أو البطاقة القديمة، فيبقى `rememberedFocusKey` على **البطاقة التي غادرتها**.
3. عند 350ms أو 1500ms يعمل `ensureVisibleFocus`، يرى `getCurrentFocus() == null`، فيستدعي `AppNav.restoreFocusKey(decor, rememberedFocusKey)` → يرجع إلى البطاقة السابقة ويستدعي `scrollToPosition` لها.
4. إذا حدث هذا في منتصف ضغطات سريعة، يحصل "قفز للخلف" ثم هبوط جديد — حلقة.

الكود الصحيح:
```java
// LayaliActivity: خطّاف تعلنه الشاشات
protected boolean navLandingPending() { return pendingNavPos >= 0; }
// Home/Live/Browse: return pendingGridPos >= 0 || pendingRowIdx >= 0;

// onResume: تحقّق واحد فقط، وابدأ البحث عن التركيز فقط إن لم يكن هناك هبوط جارٍ
h.postDelayed(() -> {
    if (resumed && !isFinishing())
        resetSurface("resume-settled", !navLandingPending());
}, 350L);
// احذف مؤقّت 1500ms: يعمل بعد أن بدأ المستخدم يتنقّل.
```
وفي `ensureVisibleFocus` (سطر 145) أضف في الأعلى:
```java
if (navLandingPending()) return true; // الهبوط الجاري سيضع التركيز بنفسه
```

### F3 — ذاكرة التركيز تُسجَّل قبل أن يستقر التركيز

الملفات: `LayaliActivity.java:419-433`، `AppNav.java:865-874`، `AppNav.java:671-712`.

الكود الخاطئ:
```java
boolean handled = super.dispatchKeyEvent(e);
if (e.getAction() == KeyEvent.ACTION_DOWN && !isFinishing())
    rememberFocus(getCurrentFocus());
return handled;
```
عندما يتحرك التركيز عبر `FocusFinder` (البطل، الأزرار، الحوارات) قد لا يستقر التركيز الجديد إلا في تمرير تخطيط لاحق. التسجيل الفوري يحفظ **الوجهة القديمة**. النتيجة: بعد العودة من المشغّل أو فتح شاشة جديدة، الاستعادة تعيدك خطوة إلى الوراء.

الكود الصحيح: سجّل بعد التخطيط:
```java
if (e.getAction() == KeyEvent.ACTION_DOWN && !isFinishing()) {
    final View decor = getWindow().getDecorView();
    decor.post(() -> rememberFocus(getCurrentFocus()));
}
```
ونفس الشيء في `AppNav.TopBarCallback` (سطر 865-874).

أيضًا `AppNav.restoreFocusKey` (سطر 671-712) يستخدم نفس نمط F1: `scrollToPosition` ثم محاولة واحدة بعد 120ms، ويُعيد `true` قبل أن يصل التركيز. يجب أن يعيد `true` فقط عند نجاح `requestFocus()`، وإلا يعيد المحاولة بحارس جيل.

### F4 — تعدد المعالجات: نفس الزر يُقرَّر في مكان مختلف حسب الحالة

الملفات: `HomeActivity.java:1506-1735`، `LiveActivity.java:904-985`، `BrowseActivity.java:407-425`، `LayaliActivity.java:283-367`، `AppNav.java:946-1052`.

الخاطئ (نمط متكرر):
```java
if (barItem == null && !inContent) return false;
...
if (focused == null) return false;           // AppNav.java:952
```
```java
View focused = getCurrentFocus();
if (focused == null) return false;           // LayaliActivity.java:298
```
عند الهبوط المعلّق (`focused == null`) تخرج كل الطبقات بـ `false` فيصل الزر إلى `FocusFinder` من "لا شيء"، فيختار أول عنصر قابل للتركيز في الشجرة (الشريط العلوي أو R). هذا يفسّر جزءًا من "التركيز يقفز إلى الأعلى".

الإصلاح (المرحلة الثانية، بعد F1-F3):
- حالة "هدف معلّق" واحدة في `LayaliActivity` تعلنها الشاشات.
- `routeNavKey` و`handleTopBarKey` يقبلان `pending` كأساس بدل `focused == null`.
- بعد نجاح ذلك: نقل معالجات الشبكة من Home/Live/Browse إلى النواة، والسماح للشاشات بتجاوز الحالات الخاصة فقط (البطل، البث الجانبي).

### F5 — فروع `posterRow` في النواة بلا هدف معلّق

الملف: `LayaliActivity.java:303-318`.

الكود الخاطئ:
```java
if (r.action == NavPolicy.Action.MOVE_WITHIN && target >= 0)
    row.getChildAt(target).requestFocus();
return r.consume;
```
نفس مشكلة F1: النتيجة مُهمَلة، والزر يُستهلك دائمًا. في صفوف البطاقات لا يحتاج `requestFocus` غالبًا انتظارًا (العرض موجود)، لكن عند إعادة بناء الصفوف (Hero/صفوف Home) قد يفشل بلا أي بديل.

الكود الصحيح:
```java
if (r.action == NavPolicy.Action.MOVE_WITHIN && target >= 0) {
    View next = row.getChildAt(target);
    if (next == null || !next.requestFocus()) return false; // دع الشاشة/النظام يحاول
}
return r.consume;
```

### F6 — الوميض الأبيض عند الانتقال (فرضية تحتاج إثباتًا على الجهاز)

الملفات: `res/values/themes.xml`، `EntryActivity.java:198`، `res/drawable/bg_unified.xml`، `res/drawable/splash_bg.xml`.

ما رأيته:
- خلفية النافذة داكنة (`#08090D`)، فلا يكون الوميض من `windowBackground`.
- `overridePendingTransition` موجود في `EntryActivity` فقط. باقي الشاشات (Home, Browse, Live, Player, Detail, ...) تستخدم انتقال النشاط الافتراضي للنظام، و`AppTheme` لا يحدد `android:windowAnimationStyle`.

الإصلاح المقترح (لا يُطبَّق قبل لقطة تلفاز تُثبت السبب):
```xml
<style name="AppWindowAnim" parent="@android:style/Animation.Activity">
    <item name="android:activityOpenEnterAnimation">@anim/anim_dark_in</item>
    <item name="android:activityOpenExitAnimation">@anim/anim_dark_out</item>
    <item name="android:activityCloseEnterAnimation">@anim/anim_dark_in</item>
    <item name="android:activityCloseExitAnimation">@anim/anim_dark_out</item>
</style>
```
مع `android:windowAnimationStyle` في `AppTheme`، وأيقونات `alpha 0→1` و`1→0` بمدة 160ms.

### F7 — LTR غير مثبت على الجهاز (لا عيب ظاهر في الكود)

`AppLocale.wrap` يضبط `cfg.setLayoutDirection(locale)`، و`UiAdaptive.isRtl` يقرأ `Configuration.getLayoutDirection()`، و`LayaliActivity.onCreate` يثبّت اتجاه decor. الخط ظاهرًا متسق. لا أستطيع الحكم دون الجهاز. نقطة للمراقبة: `Locale.setDefault(locale)` تغيير عام للعملية كلها وقد يؤثر على مكتبات المشغّل والترجمة.

### F8 — ملاحظة صغيرة

`LayaliActivity.java:357-364`: القائمة غير الشبكية (Sources) تتحرك بـ `horizontalDelta` عند LEFT/RIGHT في قائمة عمودية. سلوك غير متوقع، منخفض الأثر.

---

## 3) خطوات إعادة الإنتاج على تلفاز المالك (قبل أي إصلاح)

سجّل الشاشة بهاتف أو بمسجّل التلفاز، وعدّ الضغطات مقابل حركات التركيز إطارًا بإطار. اجمع معها سجل التشخيص من `DiagActivity` (`ui.focusIssue`, `ui.surface repair`, `surface repaired ...`).

| # | الشاشة | الخطوات | ما نبحث عنه | العيب المتوقع |
|---|--------|---------|-------------|----------------|
| R1 | Home | 4× Down ثم 4× Up بسرعة أقل من 1 ثانية | هل يقفز التركيز إلى الشريط العلوي/R أثناء التسلسل؟ | F2، F4 |
| R2 | Home | Down لبدء الهبوط، ثم انتظر 1.5 ثانية دون لمس | هل يعود التركيز/التمرير في اللحظة 1500ms؟ | F2 |
| R3 | Home | انزل إلى شبكة القنوات، اضغط يسار/يمين 10 مرات بسرعة | عدد الخطوات مقابل عدد الضغطات | F1 |
| R4 | Live | تنقّل سريع بين الصفوف ثم عد إلى فئة، ثم Back إلى الفئة | هل القفز/الرجوع صحيح؟ | F1، F4 |
| R5 | Movies/Series | Down إلى الشبكة، اضغط Down مطولًا، ثم Up عبر الشرائط | هل تظهر صفوف إضافية أو يختفي التركيز؟ | F4، F5 |
| R6 | أي شاشة | افتح بطاقة → مشغّل → Back | هل يعود التركيز إلى نفس البطاقة؟ | F3 |
| R7 | انتقال | Home → Live → Movies → Home | هل توجد لقطة بيضاء بين الشاشتين؟ | F6 |

معيار النجاح: لكل R، فيديو "قبل" و"بعد" بنفس التسلسل وبنفس السرعة.

## 4) خطة الإصلاح المرتّبة (أسبوعان، مدفوعة ومحدودة)

| اليوم | العمل | الملفات | الإثبات |
|------|-------|---------|--------|
| 1-2 | إعادة إنتاج R1-R7 وتسجيل "قبل" + جمع سجل التشخيص | لا تعديل | فيديو + سجل |
| 2-3 | نموذج بصري معتمد من المالك لسلوك التركيز (Home صف واحد، Live، Browse) | وثيقة | موافقة المالك |
| 3-4 | F2 + F3: إيقاف سرقة التركيز | LayaliActivity، AppNav | R2، R6 قبل/بعد |
| 4-6 | F1 + F5: هدف معلّق واحد في النواة + حارس جيل | LayaliActivity | R3، R5 |
| 6-8 | F4: توحيد مالك أزرار الشبكة | LayaliActivity + 3 شاشات | R1، R4 |
| 8-9 | اختبار JVM لآلة الهبوط + إبقاء 36 مجموعة خضراء دون إضعاف أي تحقق | test/ | `run_tests.ps1` |
| 9-10 | إصلاح F6 فقط إن أكّد الفيديو السبب | themes.xml + anim | R7 |
| 10-12 | لقطات تلفاز "بعد" لكل السيناريوهات + تقرير | — | فيديو |

خارج نطاق المرحلة الأولى: بوسترات/أيقونات متابعة المشاهدة، ترتيب الفئات، تذكير المباراة، الإحساس Premium.

## 5) ما لم أتحقق منه

- لا اتصال لي بتلفاز المالك؛ كل ما فوق قراءة كود، ولم أشاهد أي سلوك على الجهاز.
- لم أشغّل الاختبارات ولا البناء (التدقيق قراءة فقط).
- `build.log` الموجود يخص آخر بناء (v1.3 apk، 2026-12-19 21:23) ولم أعِد إنتاجه.
- العدد: 125 ملف Java تحت `app/src/main/java` و36 ملف اختبار — مطابق لوصف التسليم (نحو 122 و36).
- لا توجد مفاتيح توقيع داخل المجلد (بحث عن `*.jks/*.keystore/*.p12/*.pfx/*.apk`): نظيف.
