# Layali TV (ليالي) — formerly ITPV EL GOLEA

مشغّل IPTV ناضج بواجهة سينمائية بنفسجية لأندرويد: هاتف وتلفاز (Android TV)،
عربي/إنجليزي مع RTL كامل وخطوط Cairo/Almarai.

Modern IPTV/media player for Android phone + TV. Java + Gradle.
The whole UI is built programmatically (no layout XML); one adaptive shell
serves both form factors: floating bottom bar on phones, leading icon rail on TV.

## الميزات / Features
- **كتالوج موحّد متعدد المصادر**: M3U / Xtream / Stalker / Stremio
  في واجهة واحدة، بلا تكرار (نفس العمل من مصادر متعددة يُوحَّد مع بدائل عند الفشل).
  المصادر المنقطعة/المنتهية لا تساهم بشيء، وحالتها تظهر بحلقة حول صورة الحساب
  (خضراء = سليم، حمراء = مشكلة، كهرمانية = لم يُفحص بعد).
- **الرئيسية**: هيرو متحرك (تبديل 8 ثوانٍ)، «متابعة المشاهدة» ببوسترات كاملة
  والوقت المتبقي، صفوف أفلام/مسلسلات/قنوات/مفضلة + «لأنك شاهدت» مع «عرض الكل».
- **مباشر / أفلام / مسلسلات**: شاشات مخصصة، بوسترات ممتلئة الحواف (2:3 للأفلام،
  قصّ ممتلئ لشعارات القنوات)، هيرو قسم، ترتيب (افتراضي/اسم/جودة)، EPG الآن/التالي عند توفره.
- **بحث موحّد**: أفلام + مسلسلات + قنوات، تطبيع عربي، بحث حديث محفوظ.
- **التفاصيل**: خلفية سينمائية، شرائح ميتا حقيقية فقط (جودة/سنة/مجموعة/مصدر)،
  قصة وطاقم وإخراج وتقييم ومدة من اللوحة إن وُجدت، بدائل مصادر، «مشابهة»، واستئناف.
- **المسلسلات**: مواسم كحبوب وحلقات ببطاقات 16:9 مع تقدم كل حلقة.
- **المشغّل**: Media3 ExoPlayer؛ مباشر (تنقّل قنوات) مقابل VOD (بحث ±10ث وتقدّم)،
  لوحة إعدادات (جودة/سرعة/صوت/ترجمة/ملاءمة شاشة)، بدائل تلقائية عند الفشل،
  وترجمة تلقائية بلغة مفضلة من أي مصدر (Sidecar + OpenSubtitles بخط Cairo/Almarai).
  لمشاهدة ترجمة OpenSubtitles: أضف المفتاح واسم المستخدم وكلمة المرور من الإعدادات.
- **الملفات**: مفضلة وسجل مشاهدة لكل ملف (ترحيل تلقائي من السجل العام القديم)،
  ملف أطفال يفرض فلتر +18 بلا استثناءات، وPIN اختياري لبوابة الدخول (يُحفظ كهاش فقط).
- **فلترة لحظية**: +18 والأطفال والمصادر المنقطعة تُخفى وقت العرض في كل الشاشات.
- **مزامنة Google Drive** اختيارية (سجل/مفضلة/ملفات/إعدادات) بلا أي بيانات اعتماد في الشيفرة.
- **الحارس (Guard)**: تشخيص أخطاء البث والواجهة على الشاشة، HUD داخل المشغّل
  (ضغطة مطولة / INFO / MENU)، تقارير محلية تُشارك يدويًا فقط مع محو الروابط وكلمات المرور.

## التخزين / Storage (لا Room ولا Realm)
- **SQLite إطارية** (`CatalogDb`): كتالوج القنوات الموحّد على القرص (تمثيليون + بدائل)،
  بلا اعتماديات إضافية وبصمة APK صغيرة.
- **SharedPreferences**: مفضلة وسجل لكل ملف، إعدادات، وحالات المصادر.
- المصادر (رابط/كلمة مرور) مشفّرة AES-GCM بمفتاح Android Keystore.

## البناء / Build (PowerShell)
```powershell
cd 'D:\App\ITPV ELGOLEA'
.\build.ps1 -Test        # اختبارات النواة (76) + الحارس (48) ثم بناء APK
.\gradlew.bat assembleRelease
# APK: app\build\outputs\apk\release\app-release.apk
adb install -r app\build\outputs\apk\release\app-release.apk
```

## التحكم / Controls
- الهاتف: لمس وسحب؛ الشريط السفلي: الرئيسية ← Live TV ← أفلام ← مسلسلات،
  والأفاتار يفتح ورقة «المزيد» (الحساب/المصادر/الإعدادات/الملفات/التشخيص).
- التلفاز: D-Pad كامل مع تركيز مرئي؛ الشريط الجانبي فيه كل الوجهات.
- المشغّل: أعلى/أسفل أو CH+/CH- = قناة (مباشر)، يمين/يسار = بحث ±10ث (VOD)،
  OK = الأزرار، ضغطة مطولة = القياسات. رجوع في الرئيسية يمسح الفلاتر أولًا.

## الهيكل / Layout
`app/src/main/java/dev/layali/tv` (package `dev.layali.tv`)
- النواة النقية (مختبرة): `Channel`, `M3uParser`, `Source`, `ContentFilter`, `StreamScore`
- البيانات: `Catalog` + `CatalogDb` (SQLite), `Store`, `SyncEngine`, `XtreamCatalog`, `StremioClient`, `StalkerClient`, `CloudRepoClient`
- الواجهة: `HomeActivity`, `LiveActivity`, `BrowseActivity`, `SearchActivity`,
  `DetailActivity`, `SeriesDetailActivity`, `PlayerActivity`, `AppNav` (القشرة), `Theme`
- الترجمة: `SubtitleFetcher`, `OpenSubsClient` (خطوط Cairo/Almarai مدمجة)
- `guard/`: الحارس والتشخيص (Redactor, EventLog, Diagnosis, Watchdog, PlayerGuard)

خارطة الواجهة الكاملة (مراحل 0–8): `ROADMAP_UI_AR.md`.
