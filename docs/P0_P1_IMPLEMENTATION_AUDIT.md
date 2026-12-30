# ممیزی اجرایی P0 و P1 سازه‌بان

**شاخه:** `feature/offline-autonomy-foundation-v1`  
**commit مبنا:** `367039cb9913156a70a4e225e81226546ef18a0c`  
**هدف:** ثبت شواهد و موانع واقعی؛ این سند گواه تکمیل همه قابلیت‌های محصول نیست.

## خلاصه وضعیت

- **CI و ساخت:** موفق؛ آزمون‌های governance/unit و Room migration instrumentation اجرا شده‌اند. APK انتشار نیز ساخته، امضا و fingerprint آن با گواهی پایدار تطبیق داده شده است.
- **P0 حفظ داده:** Room و Outbox محلی وجود دارند. worker پشتیبان‌گیری محلی با manifest و SHA-256 وجود دارد؛ اما آرشیو رمزنگاری نشده و مسیر restore خودکار/اتمیک در این worker وجود ندارد.
- **همگام‌سازی:** صف محلی اثبات شده؛ endpoint ایرانی، احراز هویت و sync انتها‌به‌انتها اثبات نشده‌اند.
- **P1 حریم داده:** policy در دستیار اصلی اعمال می‌شود، نه در همه مسیرهای ارسال شبکه.
- **AI و رسانه:** runtime متنی محلی با اولویت GPU و fallback CPU در سورس وجود دارد؛ GPU واقعی روی Poco X5 تأیید نشده. موتور واقعی تولید تصویر/ویدئوی مولد به Studio متصل و روی گوشی آزموده نشده است.

## ۱. پایگاه داده و مهاجرت

فایل `app/src/main/java/ir/sazehban/app/data/SazehbanDatabase.kt`:
- Room database نسخه ۱۹ و `exportSchema = true`.
- مهاجرت‌های صریح ۱→۲ تا ۱۸→۱۹ به builder داده شده‌اند.
- در builder بررسی‌شده `fallbackToDestructiveMigration` مشاهده نشد.
- اجرای مرحله «Run Room migration instrumentation tests» در CI مورخ ۳۰ دسامبر ۲۰۲۶ موفق بوده است.

**محدودیت:** این نتیجه، آزمون مهاجرت روی دستگاه واقعی کاربر یا پوشش تمام نسخه‌های نصب‌شده در بازار را اثبات نمی‌کند.

## ۲. صف عملیات آفلاین

در `SazehbanDatabase.kt`:
- جدول `sync_outbox`، وضعیت‌های PENDING/SENDING/SYNCED/CONFLICT/FAILED و کلید یکتای idempotency وجود دارد.
- repository محلی enqueue و اعتبارسنجی سازمان/پروژه را انجام می‌دهد.
- وجود Outbox به‌تنهایی ارسال واقعی، retry پایدار، احراز هویت سرور، idempotency سمت سرور یا حل تعارض را اثبات نمی‌کند.

**وضعیت:** زیرساخت صف محلی موجود؛ همگام‌سازی واقعی تأییدنشده.

## ۳. سیاست خودمختاری و حریم داده

فایل‌ها:
- `app/src/main/java/ir/sazehban/app/ai/autonomy/SazehbanAutonomyPolicy.kt`
- `app/src/main/java/ir/sazehban/app/ai/autonomy/RemoteAiConsentStore.kt`
- `app/src/main/java/ir/sazehban/app/AiAssistantActivity.kt`

شواهد:
- دستیار اصلی پیش از اجرای تحلیل پروژه policy را فراخوانی می‌کند.
- تحلیل پروژه به مسیر محلی/قاعده‌محور محدود شده و ارسال prompt را مجاز نمی‌کند.
- consent ذخیره‌شده default-deny است؛ policy برای AI خارجی انتخاب صریح هر درخواست، consent، شبکه، endpoint، credential و prompt عمومی را لازم می‌داند.
- تست‌های واحد policy در CI موفق بوده‌اند.

محدودیت‌ها:
- اتصال gate به همه transportها، Studio، OCR، research و workerها اثبات نشده است.
- در call site دستیار، وضعیت READY با وجود فایل مدل نصب‌شده تعیین می‌شود؛ این لزوماً به معنی آماده بودن runtime پس از initialize نیست. باید وضعیت runtime واقعی از وضعیت نصب مدل جدا شود.
- آزمون end-to-end عدم خروج داده حساس از همه مسیرهای شبکه وجود ندارد.

## ۴. runtime مدل محلی و GPU

فایل `LiteRtLocalLanguageModelRuntime.kt`:
- تلاش برای GPU و سپس fallback به CPU وجود دارد.
- بررسی hash مدل و حافظه و گزارش backend فعال وجود دارد.
- cleanup خطاهای candidate محافظت شده است.

**محدودیت:** هیچ شواهدی از اجرای موفق inference با GPU روی Poco X5 ارائه نشده است. نصب مدل، initialize واقعی، پاسخ‌دهی فارسی، پایداری حافظه/دما و زمان پاسخ باید روی دستگاه هدف آزموده شود. GPU اختصاصی مستقل با تقسیم نرم‌افزاری ایجاد نمی‌شود.

## ۵. پشتیبان‌گیری و بازیابی

فایل `app/src/main/java/ir/sazehban/app/AutomaticBackupWorker.kt` وجود دارد و:
- از دیتابیس snapshot می‌گیرد، WAL checkpoint و SQLite integrity check را بررسی می‌کند.
- دیتابیس، فایل‌های خصوصی برنامه، no-backup و SharedPreferences غیرحساس را در ZIP محلی قرار می‌دهد.
- manifest نسخه‌دار و SHA-256 برای فایل‌های آرشیو می‌سازد و آرشیو را پس از verify منتشر می‌کند.
- هفت نسخه اخیر را نگه می‌دارد.

محدودیت‌های مهم:
- ZIP رمزنگاری نشده است؛ بنابراین نباید آن را پشتیبان امن برای انتقال/ذخیره بیرون دستگاه دانست.
- worker مسیر restore ندارد؛ restore اتمیک و بازگردانی کنترل‌شده SharedPreferences/پیوست‌ها پیاده‌سازی یا آزموده نشده است.
- backup داخل فضای خصوصی همان نصب قرار دارد؛ حذف برنامه یا خرابی دستگاه می‌تواند آن را از بین ببرد.
- آزمون round-trip واقعی backup → پاک‌سازی → restore → تطبیق DB و hash پیوست‌ها اثبات نشده است.

**وضعیت:** پشتیبان‌گیری محلی با صحت‌سنجی checksum وجود دارد؛ حفاظت رمزنگاری‌شده و بازیابی کامل بسته نشده است.

## ۶. Studio و تولید رسانه

- `MediaStudioActivity.kt` از Media3 برای ساخت MP4 از تصاویر/صوت انتخابی و TTS دستگاه برای گویندگی استفاده می‌کند.
- این قابلیت تدوین/خروجی محلی است، نه text-to-video مولد.
- مسیر تولید تصویر جدید از prompt و نمایش رندر واقعی داخل همان صفحه به موتور مولد متصل و آزموده نشده است.
- تولید GIF و صدای مولد مستقل نیز با آزمون عملی تأیید نشده است.

**وضعیت:** رندر واقعی AI هنوز معیار پذیرش را پاس نکرده است.

## ۷. نتیجه CI و artifact

Workflow run: `52759996514`  
Job: `163298057429` — نتیجه: `success`

مراحل موفق:
- governance و unit tests
- Room migration instrumentation tests
- ساخت debug APK آزمایشی
- ساخت release APK
- بررسی package/version/signature
- بارگذاری artifact امضاشده

Release artifact:
- نام: `sazehban-release-signed-v1.30.0-build-2263`
- Artifact ID: `18245154192`
- versionName: `1.30.0`
- versionCode: `2263`
- امضای APK با گواهی پایدار تطبیق داده شد؛ SHA-256 گواهی: `faec30890e778a36ab03fd001d96c387ab6b087e47d7f304d087acb891d67367`

**محدودیت:** CI نصب و اجرای APK روی Poco X5 کاربر را اثبات نمی‌کند و تولید رندر AI را نیز نمی‌سنجد.

## کارهای باز P0

1. طراحی و پیاده‌سازی backup رمزنگاری‌شده با کلید قابل‌بازیابی و بدون وابستگی به Keystore نصب قبلی.
2. پیاده‌سازی restore با اعتبارسنجی manifest/path/checksum، جلوگیری از path traversal، staging، توقف امن DB، جایگزینی اتمیک و rollback.
3. آزمون round-trip شامل دیتابیس، پیوست‌ها، فایل‌ها و تنظیمات غیرحساس.
4. افزودن مقصد پشتیبان خارج از نصب (انتخاب کاربر/سرور) و آزمون بازیابی پس از نصب پاک.
5. تکمیل worker همگام‌سازی، endpoint واقعی ایرانی، احراز هویت، retry، idempotency سمت سرور و conflict resolution.
6. آزمون قطعی شبکه، airplane mode، reboot، تکرار درخواست و قطع حین انتقال.

## کارهای باز P1

1. فهرست‌برداری از همه نقاط شبکه در Assistant، Studio، research، OCR، model download و workerها.
2. اعمال gate درست پیش از serialize/upload، بر اساس طبقه‌بندی واقعی داده.
3. الزام consent ذخیره‌شده و انتخاب صریح per-request برای هر provider خارجی؛ default-deny.
4. آزمون instrumented/end-to-end اثبات‌کننده عدم خروج داده پروژه/مالی/شخصی.
5. جداسازی «مدل نصب‌شده» از «runtime آماده» و تعیین READY فقط پس از initialize موفق.
6. آزمون روی Poco X5: GPU/CPU fallback، حافظه، دما، crash، فارسی و زمان پاسخ.

## معیار بسته‌شدن

- P0 با restore رمزنگاری‌شده و round-trip موفق، migration و sync واقعی بسته می‌شود.
- P1 با پوشش تمام نقاط خروج شبکه و آزمون عدم افشای داده بسته می‌شود.
- قابلیت AI رسانه‌ای فقط با تولید رندر جدید از prompt، نمایش داخل اپ و ذخیره موفق روی دستگاه هدف پذیرفته می‌شود.
- CI سبز یا وجود کد، جای آزمون عملی گوشی را نمی‌گیرد.
