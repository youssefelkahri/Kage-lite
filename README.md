# Kage Lite

<div dir="rtl">

تطبيق مشاهدة خفيف لأندرويد (هاتف وتابلت وتلفاز) يعمل بإضافات CloudStream. حجمه نحو 10 ميجا، ومكتوب بـ Kotlin وJetpack Compose.

**[تحميل آخر نسخة (APK)](https://github.com/youssefelkahri/Kage-lite/releases/latest/download/Kage-Lite.apk)** · [كل الإصدارات](https://github.com/youssefelkahri/Kage-lite/releases) · أندرويد 7 أو أحدث، ملف واحد للهاتف والتلفاز

**المميزات**

- صفحة رئيسية من TMDB، والتشغيل من الإضافات التي يثبّتها المستخدم
- واجهة تلفاز كاملة بالريموت، وواجهة هاتف وتابلت
- متجر إضافات، وتحديثها تلقائياً، وترتيبها
- بث مباشر من قوائم M3U وXtream مع دليل البرامج
- متابعة المشاهدة، وترجمة، ونافذة صغيرة، ونسخة احتياطية
- تحديث من داخل التطبيق عند صدور نسخة جديدة
- العربية والإنجليزية والفرنسية

**أول استعمال:** افتح الإعدادات ثم الإضافات، وثبّت ما تريد من المتجر أو أضف رابط مستودع CloudStream.

**البناء**

1. ثبّت JDK 17 أو أحدث وAndroid SDK 37.
2. اختياري: انسخ `private.properties.example` إلى `private.properties` وضع مفتاح TMDB الخاص بك. بدونه تعمل الرئيسية من الإضافات فقط.
3. اختياري: انسخ `keystore.properties.example` إلى `keystore.properties` وضع توقيعك.
4. نفّذ `./gradlew :app:assembleRelease`

إذا نشرت نسختك، فغيّر `applicationId` في `app/build.gradle.kts` واستعمل توقيعك، وضع اسمك وروابطك في `about.properties`. رابط `GITHUB` فيه هو أيضاً المكان الذي يبحث فيه التطبيق عن نسخ جديدة.

## المطوّر والدعم

- المطوّر: **Youssef El Kahri** · [صفحته على GitHub](https://github.com/youssefelkahri)
- قناة تيليقرام: [@kagemedia](https://t.me/kagemedia)، والنسخ الجديدة تصل إليها أولاً
- لدعم المطوّر: [PayPal](https://paypal.me/shadopro) أو [Ko-fi](https://ko-fi.com/youssefelkahri)
- ولدعم المشروع مجاناً: ضع نجمة للمستودع، وشارك التطبيق، وأبلغ عن المشاكل في [Issues](https://github.com/youssefelkahri/Kage-lite/issues)

**تنبيه:** التطبيق لا يستضيف أي محتوى. هذا السورس لا يأتي بأي إضافة، أما نسخة APK فتثبّت عند أول تشغيل قائمة إضافات من مستودعات عامة. المستخدم مسؤول عن الإضافات التي يثبّتها.

</div>

---

A light Android streaming app (phone, tablet, TV) that runs CloudStream extensions. About 10 MB, written in Kotlin and Jetpack Compose.

**[Download the latest APK](https://github.com/youssefelkahri/Kage-lite/releases/latest/download/Kage-Lite.apk)** · [All releases](https://github.com/youssefelkahri/Kage-lite/releases) · Android 7 or newer, one file for phone and TV

**Features:** TMDB home page, full remote-control TV interface, extension store with automatic updates and ordering, live TV from M3U and Xtream lists with a programme guide, continue watching, subtitles, picture-in-picture, backup, updates from inside the app. Arabic, English and French.

**First use:** open Settings, then Extensions, and install from the store or add a CloudStream repository link.

**Build**

1. Install JDK 17 or newer and Android SDK 37.
2. Optional: copy `private.properties.example` to `private.properties` and add your own TMDB key. Without it the home page runs from your extensions only.
3. Optional: copy `keystore.properties.example` to `keystore.properties` and add your own signing key. Without it the APK is unsigned.
4. Run `./gradlew :app:assembleRelease`

If you publish your own version, change `applicationId` in `app/build.gradle.kts`, sign it with your own key, and put your own name and links in `about.properties`. Its `GITHUB` address is also where the app looks for new versions.

## Developer and support

- Made by **Youssef El Kahri** · [GitHub](https://github.com/youssefelkahri)
- Telegram: [@kagemedia](https://t.me/kagemedia), where new versions come first
- Support the developer: [PayPal](https://paypal.me/shadopro) or [Ko-fi](https://ko-fi.com/youssefelkahri)
- Or for free: star the repository, share the app, and report problems in [Issues](https://github.com/youssefelkahri/Kage-lite/issues)

**Note:** the app hosts no content. This source comes with no extensions; the released APK installs a list of extensions from public repositories at the first start. Users are responsible for the extensions they install.

## License

GPL-3.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
