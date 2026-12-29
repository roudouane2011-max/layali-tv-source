# المساهمة — Contributing to Layali TV

English below the Arabic. Same rules in both languages.

**الحالة:** هذا المستودع **ليس مفتوح المصدر** — جميع الحقوق محفوظة
([`PROPRIETARY-NOTICE.md`](PROPRIETARY-NOTICE.md)). منشور للاطّلاع وإبلاغ العلل
واقتراح التغييرات. لا يوجد CLA ولا DCO ولا توقيع `Signed-off-by`: بإرسالك
patch أنت تؤكد فقط أن لديك حق تقديمه لهذا المشروع، وأن القبول يمنح المالك حق
ضمّه. لا تفتح PR قبل Issue قصير يصف المشكلة — المالك قد يرفض الفكرة لا الكود.

## 1. البيئة

| المطلوب | الإصدار | ملاحظة |
|---|---|---|
| JDK | **17** | CI يستخدم `temurin@17`. Kotlin `jvmTarget 17` |
| Android SDK | platform **36** + build-tools **36.0.0** | `compileSdk 36`؛ `direct` يستهدف 34 و`play` يستهدف 36 |
| Gradle | **8.9** عبر wrapper (AGP 8.7.3) | لا تُشغّل `gradle` النظامي |
| Python 3 | أي إصدار حديث | `tools/gate.sh` يستدعيها لفحوص 6–14 |
| `sh` (Git Bash على Windows) | — | `tools/run-tests.sh` هو البوابة السريعة |

**minSdk = 24**: ممنوع أي API أحدث من 24 في الكود، ويشمل ذلك أصناف JDK التي
دخلت في Java 8+ مثل `java.nio.file`، `java.util.Base64`، `java.time.*`،
`String.join`، `List.of`، `.strip()`، `.isBlank()`، `.repeat()`،
`java.util.random`، `HexFormat`. `test/ApiLevelTest.java` يمسح كل
`app/src/main/java` ويفشل البوابة، وCI يفشل على أي خطأ lint من `NewApi`.

## 2. قبل أي commit

```bash
tools/run-tests.sh                      # المجموعات النقية + 10 فحوص
./gradlew :app:layaliGate               # البوابة نفسها من داخل Gradle
./gradlew :app:testDirectDebugUnitTest :app:testPlayDebugUnitTest
./gradlew :app:lintPlayDebug :app:lintDirectDebug
```

البوابة **fail-closed**: أي فحص أحمر = لا APK. لا تُخفّض فحصًا لتعديلك يمر؛
إن كان الفحص نفسه خاطئًا، صحّحه في commit منفصل مع سبب مكتوب.

الفحوص الأربعة عشر (`tools/gate.sh`): 1 تطابق القوائم، 2 بلا بنفسجي، 3 أرقام غربية،
4 `supportsRtl`، 5 `version.properties` مصدر الهوية، 6 جرد الشاشات
(كل Activity/receiver/service معلن له صنف)، 7 تصاعد `versionCode`،
8 اكتمال DDL لسطوح `layali*`، 9 صدق نكهة Play، 10 أن `Distribution.PLAY` ثابت
ترجمة لا قراءة انعكاسية. أضيفت بعد مراجعة واجهة البث (2026-12-28) ثلاثة فحوص
تخدم كل الصفحات لا صفحة واحدة: 11 ألا يدخل `Locale.getDefault()` في استدعاء
تنسيق وقت/أرقام — لأنه يُخرج أرقامًا هندية شرقية على جهاز عربي بينما يبقى المصدر
غربيًا، فلا يراه الفحص 3؛ 12 ألا يُعاد كتابة لون له رمز في `DesignTokens`
حرفيًا خارج `design/`؛ 13 أن قاعدة أعمدة الشبكات تعيش في `GridColumnsPolicy`
وحدها، وألا يظهر عدد أعمدة مكتوب رقمًا في `GridLayoutManager`؛ و14 ألا تُستدعى
`android.util.Log` خارج `guard/` — لأن التشخيص الذي لا يصل إلى `report()` لا يُقرأ
على تلفاز المالك.

## 3. القواعد التي لا تُناقَش

* **الهوية:** أسود `#050505` + ذهبي `#D6A52C` فقط. لا بنفسجي، لا إطار أصفر،
  لا ظلال زجاجية، لا تعويم فوق المحتوى، خط واحد (Almarai)، أرقام غربية دائمًا.
  `gate.sh` يفشل على لون بنفسجي واحد.
* **RTL:** كل شاشة من الجذر RTL، والتوكن البادئ `start`/`end` لا `left`/`right`.
* **لا محتوى مدمج في نكهة Play:** أي ميزة تضيف قناة/راديو/فيلمًا جاهزًا تدخل
  داخل `if (!Distribution.PLAY)`. الفحص النصي وحده لا يكفي — أضف assert في
  `app/src/test/java/dev/layali/tv/PlayComplianceAndroidTest.java`.
* **تكافؤ `en`/`ar`:** أي `string` جديد في `values/` يجب أن يوجد في `values-ar/`
  بنفس المفتاح. البوابة لا تفحص ذلك حتى الآن — المراجع مسؤول.
* **لا أسرار:** لا `keystore.properties`، لا مفاتيح، لا بيانات مصادر حقيقية،
  لا APKات في المستودع. مجلد التوقيع خارج المشروع (`../layali-keys/`).
* **مصدر هوية واحد:** لا تكتب رقم الإصدار في أي ملف غير `version.properties`
  (وثيقة/سكربت/تعليق يذكر رقمًا ثابتًا = خطأ موثّق، راجع `gate.sh` check 5).

## 4. المكان الذي يدخل فيه القرار

كل قرار سلوكي جديد **صنف نقيّ** بلا `import android.` + مجموعة اختبار نقية:

```
app/src/main/java/dev/layali/tv/<Name>Policy.java   ← منطق فقط
test/<Name>PolicyTest.java                          ← main() + ok()، exit(1)
```

ثم **يجب** تسجيله في القائمتين، وإلا يفشل `ApiLevelTest`:

```bash
echo "<Name>Policy" >> test/sources.txt      # الصنف الذي يُترجم
echo "<Name>PolicyTest" >> test/suites.txt   # المجموعة التي تُشغَّل
```

نمط المجموعة (راجع `test/ExpiryPolicyTest.java`): عدّادا `checks`/`fails`،
دالة `ok(boolean, String)`، سطر ختامي `<Name>: N checks, M failed`،
`System.exit(1)` عند أي فشل. اكتب في الاختبار **السلوك الخاطئ القديم** كذلك
(bug-for-bug) حتى لا يعود — هذه هي قيمة المراجع في مشروع بلا تغطية UI.

منطق يعتمد على `android.*` ضعَه في `app/src/test/java/dev/layali/tv/`
(Robolectric، يُبنى لكل نكهة على حدة) — لا في `test/`.

## 5. الواجهة والقياس

لا يمكن للبوابة أن ترى بكسلات أو تتابع ريموت. **لا تكتب «تم التحقق» لشيء لم
تُشغّله على جهاز**: `remote_gate.ps1` (مُتبَّع في جذر المستودع) يعمل عبر ADB على
أجهزة المالك فقط ولا يُنفَّذ في CI، فنتيجته تُذكر في الـ PR ولا تُستنتج من
الأخضر. إن غيّرت تنقّلًا/تركيزًا، صوّر التسلسل
بالأزرار (Up/Down/Left/Right/OK) في وصف الـ PR — «تأكد بنفسك» ليس وصف حالة.

## 6. الإصدار

`version.properties` فقط: `versionCode` **يتزايد دائمًا** (gate check 7)،
`versionName` يتبعه. **انتبه: رفع الهوية ليس سطرًا واحدًا** — 12 مجموعة تختبر
حرفيًا `versionName=1.137` — عدّهنّ:
`grep -rl "1\.137" test/*.java` (12 ملفًا) — إضافة إلى
`test/TvFixTest.java` الذي يثبت `code 138`، فالمجموع **13 ملفًا** يجب رفعه في
نفس الـ commit. لا يُسمح ببناء على نفس الـ code دون سبب مكتوب:
الاستثناء الوحيد `GATE_ALLOW_SAME_VERSION=1` مخصّص لإعادة بناء نفس الهوية،
ومُستخدَم حاليًا في CI لهذا الفرع فقط (راجع `docs/BUILD.md` §6) ويجب حذفه عند
commit الإصدار. **لا يوجد ملف CHANGELOG في المستودع** (تحقّق 2026-12-28) —
سجل الإصدارات هو نص `## حالة المشروع بصراحة` في `README.md`؛ حدّثه بسطر واحد
ولا ترقّم إصدارًا في مكان آخر.

## 7. قالب الـ PR

`.github/pull_request_template.md` يطلب: نوع التغيير، مخرَج البوابة الحرفي،
جدول «ما تم إثباته على الجهاز»، المخاطر والتراجع. املأه بالأرقام من المخرَج
لا من الذاكرة.

---

# English

**Status:** proprietary, all rights reserved
([`PROPRIETARY-NOTICE.md`](PROPRIETARY-NOTICE.md)). Publicly readable, not
licensed for reuse. **No CLA and no DCO** — submitting a patch confirms only
that you had the right to offer it for this project. Open an issue before
writing code.

1. **Toolchain:** JDK 17, Android SDK platform 36 + build-tools 36.0.0, Gradle
   8.9 wrapper, Python 3 (gate checks 6–14). `minSdk 24` forbids every
   newer-than-24 Android API **and** post-Java-8 JDK classes
   (`java.nio.file`, `java.util.Base64`, `java.time.*`, `String.join`,
   `List.of`, `.strip()`, `.isBlank()`, `.repeat()`, `java.util.random`,
   `HexFormat`) — `test/ApiLevelTest.java` fails the gate and CI fails on
   `NewApi` lint errors.
2. **Before committing:** `tools/run-tests.sh`, `./gradlew :app:layaliGate`,
   `./gradlew :app:testDirectDebugUnitTest :app:testPlayDebugUnitTest`,
   `./gradlew :app:lintPlayDebug :app:lintDirectDebug`. The gate is
   fail-closed — red means no APK. Never weaken a check to let your change
   through; fix the check in a separate commit with a written reason.
3. **Non-negotiable:** black/gold identity with no purple and no Western
   digits anywhere; RTL from the root; no built-in content in the `play`
   flavour (gate check 9 + a `PlayComplianceAndroidTest` assertion); exact
   `en`/`ar` string parity (not gated yet — the reviewer owns it); no secrets
   or source data in commits; `version.properties` as the single identity
   source.
4. **Where logic goes:** a new behavioural decision enters as a pure
   `<Name>Policy.java` with `test/<Name>PolicyTest.java`, **registered in
   `test/sources.txt` and `test/suites.txt`** (`ApiLevelTest` fails otherwise).
   Write the old wrong behaviour into the test too, bug-for-bug. Anything
   needing `android.*` goes in `app/src/test/java/dev/layali/tv/` (Robolectric,
   compiled per flavour), never in `test/`.
5. **Proof:** the gate cannot see rendered pixels, remote sequences or touch.
   Never write "verified" for something not run on hardware; `remote_gate.ps1`
   belongs to the owner. Navigation changes must state the exact key sequence.
6. **Version:** bump `version.properties` only, `versionCode` strictly
   increasing, plus one line in the README's "حالة المشروع بصراحة" section
   (there is no CHANGELOG file in this repository).
