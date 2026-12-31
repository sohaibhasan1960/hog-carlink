# دليل الإصدار و«الإصدار السيئ» — HOG CarLink

دليل يدوي لمن ينشر الإصدار (المالك أو جلسة Claude بإذنه). لماذا هكذا: ADR 0063 (مصدر التحديث والإصدار السيئ)
وADR 0064 (R8 و`smokeRelease`) وADR 0065 (CI وحدود السجل).

- **المستودع:** كل أوامر `gh` هنا على `sohaibhasan1960/hog-carlink` (`UpdateLogic.REPO`). **لا أمر على المستودع الأصلي.**
- **الملف:** `hog-carlink-<versionName>.apk`، والوسم `v<versionName>` (مثل `v4.1.1-hog.57`).
- **الأسرار:** ملف خصائص التوقيع ومفتاحه خارج المستودع (`%USERPROFILE%\.android-keys\`). لا تُفتح ولا تُطبع ولا تُنسخ في أي ملف هنا.

الأوامر من `android/` في Git Bash، و`JAVA_HOME` يشير إلى JDK 21. ومسار الـ SDK في `android/local.properties` (`sdk.dir`)، ويُرمز له أدناه بـ `<SDK>`.

## 1. قبل النشر

1. الاختبارات والفحص:
   - `./gradlew testDebugUnitTest lintRelease`
   - من جذر المستودع: `python -X utf8 -m unittest tools/test_logdiag.py tools/test_logdigest.py`
2. ناتج R8 بلا مفتاح الإصدار: `./gradlew assembleSmokeRelease`.
   - المهمة `verifySmokeReleaseR8` تعمل تلقائياً. تقرأ `mapping.txt` و`usage.txt` (ما حذفه R8)، وتفشل إن أُعيدت تسمية صنف أو حُذف
     صنف كامل من الحزم المحفوظة بـ `-keep` (`r8KeptPrefixes`)، أو غاب صنف يُستدعى باسمه. جُرّبت: حذف قاعدة Bouncy Castle ← تفشل (69 صنفاً).
     وحذف R8 لأصناف المكتبات خارج تلك الحزم طبيعي. قائمة `r8KeptPrefixes` في `build.gradle.kts` تُعدَّل مع `proguard-rules.pro`.
   - **لا تراه المهمة:** حذف `-dontobfuscate` وحده، وقاعدة `-keep` بلا `{ *; }` (تُحذف الأعضاء ويبقى الصنف)، وأي حزمة خارج القائمة،
     ومهام `bundle`/`install`/`package` (تعمل مع `assemble` فقط). فبعد أي تعديل لقواعد R8 جرّب الـ APK على الهاتف.
   - ثبّت `app-smokeRelease.apk` على الهاتف بجانب الإصدار، وجرّب المسارات التي مسّها الإصدار.
   - على المنصّة: أوامر `cmd` في نسخة غير قابلة للتصحيح تحتاج فتح شاشة «للمطوّرين» يدوياً (`DebugCmdGate`).
3. البناء: `./gradlew assembleRelease`.
   - المهمة `archiveReleaseOutputs` تنسخ الـ APK و`mapping.txt` وملف `SHA256SUMS.txt` إلى:
     `android/app/build/outputs/hog-release/release/<versionName>/`
4. **فحص التوقيع (قياس، 09 R6 ب):**
   ```
   <SDK>/build-tools/37.0.0/apksigner.bat verify -v --print-certs \
     app/build/outputs/apk/release/app-release.apk
   ```
   - سجّل في ملاحظات الإصدار الأسطر الثلاثة: `Verified using v1 scheme`، و`v2`، و`v3`.
   - وسجّل سطر `Signer #1 certificate SHA-256 digest`. هذه البصمة علنية، ويتحقق بها فنّي المركز.
   - إن كان `v3` = `false`: سجّله ولا تغيّر الإعداد في هذا الإصدار. تفعيل v3 قرار يُكتب بعد القياس.
     قياس 2026-12-12 على 4.1.1-hog.56 بالإعداد الحالي: v2 فقط (v1 وv3 = `false`).
5. الشهادات داخل الـ APK: `unzip -l app/build/outputs/apk/release/app-release.apk | grep assets/aa/hur` يُظهر الملفين.
6. انسخ الـ APK نفسه إلى اسمين: `hog-carlink-<versionName>.apk` (للتحديث من داخل التطبيق) و`HOG-CarLink.apk` (لرابط
   «مشاركة التطبيق»، `HomeScreen.SHARE_URL`). غياب الثاني يعطّل الرابط عند الجميع.
7. **احفظ `mapping.txt` مع الـ APK على Drive** في مجلد الإصدار (معلّق للمالك: مكان الرفع). بدونه لا تُقرأ أرقام الأسطر
   في تتبّع أعطال ذلك الإصدار.

## 2. النشر

1. `gh release list --repo sohaibhasan1960/hog-carlink`: إن وُجدت مسودّة للوسم نفسه فانشرها، ولا تنشئ إصداراً جديداً.
2. **انتظر نجاح الاختبارات على الالتزام نفسه** بعد دفعه إلى `main`، ولا تنشر قبله:
   `gh run list --repo sohaibhasan1960/hog-carlink --workflow tests.yml --commit <sha>` يجب أن يُظهر `success`.
3. إصدار عادي، بالملفين معاً:
   `gh release create v<ver> hog-carlink-<ver>.apk HOG-CarLink.apk --repo sohaibhasan1960/hog-carlink --title "HOG CarLink <ver>" --notes-file <الملاحظات>`
4. نسخة تجريبية (`-test1` وما شابهها): **دائماً** `--prerelease`، فلا يعرضها التطبيق.
5. الملاحظات بالعربية، ومعها بصمة SHA-256 من الخطوة 1.4.
6. بعد النشر: `tools/release_check.sh v<ver>` يجب أن يطبع `ok`. ويعمل الفحص نفسه تلقائياً على GitHub
   (`release-check.yml`)، وفشله يعني إصداراً ناقصاً: ارفع الملف الناقص بـ `gh release upload`.

## 3. إصدار سيئ

**العلامات:** طلبات دعم متتالية بعد النشر، أو أعطال جديدة في `CrashLog` أو `LogDiag`، أو رحلة تنقطع بعد التحديث مباشرة.

### 3.1 أوقف الانتشار (دقائق)
1. احفظ نسخة من APK الإصدار السيئ في مجلده على Drive (دليل للتحليل)، إن لم تكن محفوظة.
2. حوّله إلى تجريبي:
   ```
   gh release edit v<ver-السيئ> --repo sohaibhasan1960/hog-carlink --prerelease
   ```
   فيعود `releases/latest` إلى آخر إصدار غير تجريبي، ولا يجد الفحص الجديد السيئ.
3. **ثم احذف ملف الـ APK وحده من الإصدار السيئ** (يبقى الإصدار والوسم والملاحظات):
   ```
   gh release delete-asset v<ver-السيئ> hog-carlink-<ver-السيئ>.apk --repo sohaibhasan1960/hog-carlink
   ```
   - **لماذا:** الهاتف يحفظ آخر إصدار وجده (`UpdatePrefs`). ومن فحص قبل الإيقاف يبقى عنده الشريط، وزر «تحقّق وحدّث» يثبّت
     الإصدار المحفوظ **دون سؤال GitHub من جديد**، حتى فحصه التالي (حتى 6 ساعات). ورابط الـ APK يعمل بعد التحويل إلى تجريبي.
   - بعد الحذف يفشل التنزيل بخطأ ظاهر، فلا يُثبَّت شيء.
   - والفحص التالي يكتب الإصدار السابق فوق المحفوظ، فيختفي الشريط.
   - هذا حذف دائم لملف منشور: يقرّره المالك، والنسخة على Drive هي الأصل بعده.

   - **بعد hog.75** يسأل التطبيق GitHub قبل كل تنزيل فلا يثبّت إصداراً مسحوباً (ADR 0063، تعديل 2026-12-31). لكن
     النسخ حتى hog.75 لا تفعل ذلك، فيبقى حذف الملف لازماً ما دامت مستعملة.

### 3.2 أصلح للأمام فقط
- **لا رجوع لمن حدّث:** `Updater.checkApk` يرفض `versionCode` أقل، وAndroid يمنع الرجوع دون إزالة التطبيق. والإزالة تمسح الإعدادات.
- ابدأ من آخر وسم سليم، أو اعكس الالتزام السيئ (`git revert`) على فرع.
- ارفع `versionCode` فوق السيئ، و`versionName` إلى `-hog.N+1`. التزام «Version X.Y.Z (versionCode N)» كالعادة.
- القسمان 1 و2 كاملين، ثم أبلغ من راسل الدعم.

### 3.3 بعد الحادثة
- سجّل في ملاحظات الإصدار الجديد ما كُسر وما أُصلح.
- أضف اختباراً يمنع التكرار، وقاعدة `logdiag_rules.json` بـ `fixed_in` إن ظهر العطل في السجل.
- **لا علامة حظر عن بُعد** (قرار المدير 2026-12-12): هذا الدليل اليدوي وحده.

## 4. مفتاح التوقيع

- فقد المفتاح = لا تحديث لأي مستخدم إلا بإزالة التطبيق.
- نسخة احتياطية مشفّرة في مكانين، مع تجربة فتحها فعلاً: **معلّق للمالك** (أماكن النسخ). وجود نسخة لم تُجرَّب ليس دليل استعادة.
