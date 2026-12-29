# المعمارية / Architecture

## المبدأ الحاكم: نواة نقيّة + غلاف أندرويد

كل قاعدة قرار (تنقّل، تركيز، سياسة محتوى، دمج، تشفير، حارس) موجودة في صنف
**Java نقيّ** بلا أي `import android.*`. الغلاف (`*Activity`, `AppNav`,
`ImageLoader`, `PlayerActivity`) يقرأ الحالة من النواة وينفّذ فقط.

الفائدة العملية: **94 صنفًا نقيًّا** تُترجم وتُختبر على JVM عادي في ثوانٍ،
و**69 مجموعة** اختبار بلا محاكي ولا جهاز. `test/ApiLevelTest.java` يضمن أن أي
صنف نقيّ جديد يدخل البوابة تلقائيًا.

> **تصحيح مراجعة 2026-12-28:** كان هذا الملف يذكر «87 صنفًا و61 مجموعة» وكان
> يرسم شجرة حزم (`core (pure)` / `navigation (pure)` / `data` / `ui`) **تسعة
> أصناف منها غير موجودة أصلًا**: `M3uWriter`، `CatalogMerge`، `SourceHealth`،
> `EpgParser`، `ResolveRules`، `RailFocusPolicy`، `PlayerKeysPolicy`،
> `SearchFocusPolicy`، `CloudRepoClient`. والحزم نفسها اسمية فقط: 195 من 196
> ملفًا مسطّحة في `dev.layali.tv`، و`core/` لا يحتوي إلا على `package-info.java`.
> الشجرة إذن **مقصِد (target)** لا وضع حالي، وكُتب بصيغة الحاضر. الصنف الصحيح
> في الوقت الحالي هو القسمان أدناه: «الحالي» و«المقصِد».

### الحالي (فُحص بالعدّ، 2026-12-28)

```
app/src/main/java/dev/layali/tv/     ← 195 ملف Java مسطّح في حزمة واحدة
│   (لا توجد حزم فرعية للصمم؛ التقسيم بالاسم: *Policy, *Layer*, Store*, Sb*, Catalog*)
├── core/               package-info.java فقط — الحزم مقصِد لا واقع
├── design/             DesignTokens.java (نظام التصميم الوحيد)
├── phone/              PhonePolicy.java (طبقة عرض الهاتف النقية)
└── guard/              Guard, Redactor, EventLog, Diagnosis, Watchdog,
                        PlayerGuard, Breadcrumbs, BufferProfile, RollingSum,
                        Level

app/src/direct/java/    PlotTranslator, + MlKitInit   (ML Kit محلي)
app/src/play/java/      PlotTranslator, + MlKitInit   (ممرّ النص كما هو)
app/src/main/res/       values/ + values-ar/ (تكافؤ مفاتيح تام)
app/src/test/java/      ApiLevelPolicyTest.java — ملف واحد، وصفي لا سلوكي
test/                   69 مجموعة نقية + sources.txt/suites.txt/excluded.txt
```

الأصناف النقية الفعلية (94) هي المسجّلة في `test/sources.txt` — تُقرأ من هناك،
لا تُنسَخ إلى هذا الملف (كان النسخ اليدوي سبب تقادم «87/61»). أمثلة:
`UpdatePolicy`, `WatchNextPolicy`, `PinPolicy`, `SbCrypto`, `SbJson`,
`SbMerge`, `SbPairing`, `SyncKeyEnvelope`, `SyncCipher`, `SyncKeyPolicy`,
`FallbackPolicy`, `RecoveryPolicy`, `ChannelPanelPolicy`, `ProfileLockPolicy`,
`ProgrammeReminderPolicy`, `NavPolicy`, `FocusDirectionPolicy`,
`BrowseFocusPolicy`, `TopBarPolicy`, `FocusLanding`, `HomePolicy`,
`PerfPolicy`, `TrustPolicy`, `TelemetryPolicy`, **`TelemetryConsentPolicy`**،
**`MemoryTrimPolicy`**.

### المقصِد (لم يُنفَّذ — قرار المالك)

`core/package-info.java` يرسم حدود `core / design / pages` بقاعدة «لا تعرف
صفحة internals صفحة أخرى»، وتُنفَّذ صفحة صفحة ببرهان تكافؤ. **مرحلة الصفر هي
الوحيدة الموجودة حاليًا**: الحزم اسمية، ولا يوجد أي ملف داخل `core/` غيره
`package-info.java`. من يريد التنفيذ يبدأ بنقل صنف نقيّ واحد مع اختبار تكافؤ،
لا بإعادة كتابة الشجرة.

> **تحذير:** الأصناف التالية ذكرت هذه الوثيقة أنها موجودة وهي **غير موجودة**:
> `M3uWriter`, `CatalogMerge`, `SourceHealth`, `EpgParser`, `ResolveRules`,
> `RailFocusPolicy`, `PlayerKeysPolicy`, `SearchFocusPolicy`, `CloudRepoClient`.
> مقابلها الفعلي: القراءة/الدمج في `M3uParser` + `CatalogAlternatives` +
> `CatalogPublish`، الصحة في `CatalogHealth`/`StreamScore`/`StoreHealth`،
> الدليل في `CatalogEpg` + `XmltvParser`، وقرار البديل في `PlaybackSourcePolicy`
> و`FallbackPolicy`.

## نموذج الخيوط

| من | ماذا |
| --- | --- |
| main | كل لمس/تركيز/رسم؛ لا I/O |
| `layali-*` threads | الشبكة، تحميل الأدلة، فكّ القوائم، الدمج |
| `HeroSnapshotStore.warm` | لقطة الخلفية (نُقلت خارج الـ UI thread 2026-12-20) |
| `layali-deeplink` | مطابقة رابط عميق بعد 12 ثانية كحد أقصى |
| `ImageLoader` | thread pool ثابت + ذاكرة LRU + قرص |

قاعدة: أي شيء يقرأ ملفًا أو شبكة لا يعمل على main. الحارس
(`PlayerGuard`/`Watchdog`) يراقب تجمّد main ويطلق تشخيصًا مخفيًّا للأسطر
الأولى من الـ stack.

## التخزين

* **SQLite (`CatalogDb`)** — المصادر، القنوات، الأفلام، المسلسلات، الحلقات،
  سجل المشاهدة، المفضلة. فهارس على `unified_key` لأجل فتح الروابط العميقة
  فورًا (استعلام واحد قبل أي مسح للكتالوج).
* **SharedPreferences (`Store`)** — إعدادات، PIN مُملَّح + عدّاد محاولات
  (epoch millis في `long`)، جلسة Supabase.
* **ملفات** — صور مؤقتة (`cacheDir`)، لقطة الـ Hero، نسخ احتياطي للتصدير.

## المزامنة والحقرنة (pairing)

`SbSync` يدفع/يسحب صفوف `layali_sync_records` لكل ملف شخصي، والدمج
last-write-wins في `SbMerge` (نقيّ، مختبَر). الحمولة مشفّرة `l1:` بمفتاح
مشتق من معرّف الحساب (PBKDF2) — حماية ضد انكشاف جدول المزامنة، وليست
E2E بمفتاح مستخدم. تشفير E2E (`l2:`) كامل في الكود ويغطي مسار الجهازين
اختبار نقي (`SyncTwoDeviceTest`)، لكنه ما زال مطفأً افتراضيًا حتى إنشاء
جدول `layali_account_keys` في Supabase وتفعيله صراحةً من صفحة الحساب.
التلفاز يبدأ جلسة حقرنة (`SbPairing` + `SbClient.createPairing`) برمز
6 أرقام، والهاتف يؤكّد عبر RPC، ثم يستبدل التلفاز الرمز بجلسة حقيقية
**مرة واحدة**.

## الحارس (guard)

`Guard` يسجّل أحداثًا مُنقّاة (`Redactor` يخفي بيانات الاعتماد في أي مخطّط:
`http`, `rtsp`, `rtmp`, `mms`, `udp`). في `DEBUG` فقط ينسخ السجل إلى logcat.
`Diagnosis` يحوّل الأحداث إلى سبب مقروء (`stall 2.4s cause=NETWORK`).
`Guard.ignored()` يسجّل أول إطار من `dev.layali` مرة واحدة لكل (tag, class)
بدل صمت كامل عند التقاط استثناء.

## النواة النقيّة كنظام قواعد

`NavPolicy` جدول انتقالات المناطق (TOP → HERO → CHIPS/SIDEBAR → GRID)،
`FocusDirectionPolicy` يحوّل مفتاح D-pad إلى فرق فهرس **بصري** (RTL/LTR)،
`BrowseFocusPolicy` يضبط
هندسة شبكة الملصقات وارتفاع صف واحد (حساب الاتجاه نفسه موحّد في
`FocusDirectionPolicy` منذ 2026-12-24؛ `RailFocusPolicy` الميت حُذف)، و`TopBarPolicy` ميزانيات الشريط العلوي
كنسب من ارتفاع الشاشة. التفاصيل في `docs/TV-NAV-UX-REPORT-AR.md`.

## Gradual rebuild boundaries (2026-12-21, stage 1)

Owner architecture: every page its own module over one shared core,
one in-app design system applied to all pages, Kotlin+Compose page
by page (Settings first as proof), feature freeze until the
foundation is done.

- `design/` — DesignTokens, the single design system. Theme
  delegates to it; Compose pages read it directly. No page declares
  its own colour/spacing/type/shape value.
- `core/` — shared mechanism: navigation/focus/touch, player,
  catalog/sources, account/sync, images/cache. See core/package-info.
- Pages own their screen and state only. No page knows another
  page's internals; pages talk through the core only.
- `tools/gate.sh` runs inside both build pipelines before
  packaging, fail-closed: test suites, identity scan, Western
  digits, RTL, version source, screen inventory. Screenshots, TV
  remote gate and phone touch need the owner's devices and stay a
  declared delivery step until run there.
