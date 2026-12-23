# مشخصات اجرایی محصول — استودیوی هوشمند سازه‌بان
نسخه: 1.0  
تاریخ: 2026-12-23  
وضعیت: مشخصات الزام‌آور برای پیاده‌سازی مرحله‌ای؛ قابلیت‌ها تا زمان عبور از دروازه پذیرش، «تحویل‌شده» محسوب نمی‌شوند.

## 1. تعریف محصول و تمایز راهبردی
استودیوی سازه‌بان باید یک محیط تولید محتوای چندوجهی و یکپارچه باشد؛ نه یک فرم prompt، نه پوسته‌ای برای سایت‌های دیگر و نه مونتاژگر ساده تصاویر. کاربر سناریو، هدف یا حتی توضیح صوتی می‌دهد و سیستم یک پروژه قابل ویرایش می‌سازد، مراحل را مدیریت می‌کند و خروجی واقعی تحویل می‌دهد.

تمایز موردنظر، ترکیب این قابلیت‌ها در یک جریان واحد است:
- اجرای local-first روی گوشی و ادامه پروژه بدون اینترنت.
- سرور رندر ایرانی تحت کنترل محصول به‌عنوان شتاب‌دهنده اختیاری و مستقل از سرویس‌های خارجی.
- کارگردانی تطبیقی: تولید animatic کم‌هزینه، تأیید روایت، سپس تخصیص GPU فقط به نماهای لازم.
- حافظه تداوم سریال برای حفظ شخصیت، لباس، مکان، اشیا، لحن و قواعد جهان داستان بین قسمت‌ها.
- رندر افزایشی: فقط نماها و دارایی‌های تغییرکرده دوباره ساخته شوند.
- موتورهای تخصصی قابل تعویض با Model Gateway و معیارهای کیفیت قابل اندازه‌گیری.
- خروجی قابل بازگشایی شامل MP4، صوت، زیرنویس، پروژه، منابع و گزارش QC.

این ترکیب می‌تواند محصول را متمایز کند؛ اما ادعای «اولین نمونه جهان» بدون جست‌وجوی بازار، ثبت تاریخ و مقایسه مستند نباید مطرح شود. هدف اجرایی: ساخت یکی از نمونه‌های پیشرو در معماری hybrid، local-first و تداوم تولید سریالی.

## 2. اصول غیرقابل مذاکره
1. هیچ تصویر ثابت یا فایل خالی با نام MP4 به‌عنوان فیلم معرفی نشود.
2. وضعیت job فقط بر اساس رخداد واقعی موتور تغییر کند؛ درصد پیشرفت ساختگی ممنوع.
3. نبود مدل، ناسازگاری سخت‌افزار، نبود فضای ذخیره یا قطع شبکه پیش از شروع/در زمان اجرا شفاف اعلام شود.
4. پروژه و timeline بدون سرور قابل بازشدن و ویرایش بماند.
5. مدل‌ها در APK جاسازی نشوند؛ manifest امضاشده، hash، نسخه، مجوز، حجم، نیازمندی سخت‌افزار و امکان rollback الزامی است.
6. ارسال فایل به سرور فقط با رضایت روشن کاربر، نمایش حجم/نوع داده و مقصد؛ حالت Private-only واقعی باشد.
7. هزینه تخمینی GPU، صف، زمان و فضای ذخیره پیش از کار سنگین نمایش داده شود.
8. هیچ مدل یا provider خارجی اجباری نباشد. adapterهای بیرونی فقط opt-in و قابل خاموش‌کردن.
9. هیچ خروجی مدل بدون کنترل ایمنی، حقوق محتوا، QC و بازبینی انسانی به‌صورت خودکار منتشر نشود.
10. عملیات طولانی باید idempotent، قابل لغو، قابل resume و دارای audit trail باشد.

## 3. تجربه کاربر از ابتدا تا انتها
### 3.1 ورودی ساده
کاربر می‌تواند متن سناریو، فایل متنی، تصویر مرجع، صدای ضبط‌شده یا ترکیبی از آن‌ها را وارد کند. سیستم زبان، موضوع، قالب، نسبت تصویر و مدت تقریبی را تشخیص می‌دهد؛ فرض‌ها را کنار نتیجه نشان می‌دهد و اطلاعات ضروریِ واقعاً نامعلوم را یک‌بار می‌پرسد.

### 3.2 کارگردانی هوشمند
خروجی ساختاریافته:
- logline، خلاصه و ساختار روایت؛
- شخصیت‌ها و Story Bible؛
- لوکیشن‌ها، اشیا و قواعد جهان؛
- صحنه‌ها، shot list، زاویه/حرکت دوربین، نور و ریتم؛
- متن راوی و دیالوگ تفکیک‌شده بر اساس speaker؛
- موسیقی، ambience و cueهای صوتی؛
- برآورد زمان، کیفیت، حافظه، صف و هزینه.
هر عنصر دارای ID پایدار، نسخه و منبع است. خروجی planner باید قابل ویرایش باشد.

### 3.3 پیش‌نمایش و تأیید
قبل از رندر سنگین، storyboard و animatic سبک روی گوشی تولید شود. کاربر بتواند نما را جابه‌جا، حذف، کوتاه/بلند، جایگزین یا قفل کند. تأیید کاربر یک snapshot نسخه‌دار از طرح می‌سازد؛ تغییر بعدی، نسخه قبلی را از بین نمی‌برد.

### 3.4 تولید و تدوین
سیستم هر نما را به موتور مناسب route می‌کند؛ دارایی‌های مرجع را cache می‌کند، پیشرفت واقعی را نشان می‌دهد، خطاهای هر نما را جدا ثبت می‌کند و فقط موارد معیوب را دوباره می‌سازد. Timeline چندلایه شامل ویدئو، تصویر، متن، روایت، دیالوگ، موسیقی و افکت است.

### 3.5 تحویل
بسته تحویل شامل:
- MP4 استاندارد و قابل decode؛
- WAV یا AAC نهایی؛
- SRT/VTT در صورت وجود زیرنویس؛
- کاور و thumbnail؛
- فایل پروژه و manifest دارایی‌ها؛
- گزارش QC و هشدارهای حل‌نشده؛
- فهرست مدل‌ها، نسخه‌ها، منابع و مجوزهای استفاده.
فایل نهایی immutable و دارای checksum است؛ نسخه جدید فایل قبلی را overwrite نمی‌کند.

## 4. معماری مرجع
### 4.1 Android Edge Studio
- پروژه محلی، autosave و journal تغییرات؛
- storyboard، animatic، timeline و editor؛
- renderer محلی برای still motion، 2D/2.5D، keyframe، متن، زیرنویس و composition؛
- TTS محلی فقط با اعلام موتور/زبان/کیفیت واقعی؛
- مدیریت مدل و cache با فضای قابل مشاهده؛
- صف offline و انتقال قطعه‌ای قابل resume؛
- MediaCodec/Media3 برای encode/decode و اعتبارسنجی MP4؛
- پروفایل سخت‌افزاری بر اساس SoC، RAM، GPU/NPU، API level، فضای آزاد و thermal state.

### 4.2 Control Plane در سرور ایرانی
- API Gateway: auth، tenant isolation، quota، rate limit و مجوز پروژه؛
- Job Orchestrator: DAG، dependency، priority، retry، cancellation و resume؛
- GPU Scheduler: انتخاب worker بر اساس قابلیت مدل، VRAM آزاد، صف، deadline و quality tier؛
- Model Registry: نسخه، hash، مجوز، quantization، نیازمندی، زبان و benchmark؛
- Event Bus پایدار؛
- metadata DB تراکنشی و object storage رمزگذاری‌شده؛
- audit، metrics، tracing، alerting و backup رمزگذاری‌شده.

### 4.3 Worker Pools
حداقل poolهای مستقل:
1. screenplay/reasoning؛
2. image generation و image editing؛
3. text/image-to-video؛
4. character animation / pose / lip-sync؛
5. TTS و voice processing؛
6. music و SFX؛
7. upscale، interpolation، segmentation و depth؛
8. quality control و media packaging.
هر worker stateless است؛ checkpoint و فایل‌ها در storage مشترک نگهداری می‌شوند.

### 4.4 Model Gateway
قرارداد یکسان برای providerهای محلی و اختیاری:
- capability discovery؛
- health/readiness؛
- estimate؛
- submit/poll/cancel؛
- input/output asset references؛
- model/version/license metadata؛
- deterministic seed در صورت پشتیبانی؛
- محدودیت ابعاد، مدت، فریم، زبان، VRAM و concurrency.
هیچ provider نباید منطق محصول یا داده کاربر را در خود قفل کند.

## 5. قرارداد job و وضعیت‌ها
وضعیت‌های اصلی:
DRAFT → VALIDATING → PLANNING → STORYBOARD_REVIEW → QUEUED → ASSET_GENERATION → AUDIO_GENERATION → EDITING → RENDERING → QUALITY_CHECK → READY_FOR_REVIEW → APPROVED → EXPORTED

وضعیت‌های فرعی/پایانی:
WAITING_FOR_MODEL، WAITING_FOR_NETWORK، PAUSED، CANCELLING، CANCELLED، FAILED_RETRYABLE، FAILED_FINAL، NEEDS_USER_ACTION.

قواعد:
- transitionها فقط از state machine مرکزی مجازند؛
- هر event دارای sequence number و timestamp UTC است؛
- تکرار درخواست با idempotency key نباید job تکراری بسازد؛
- retry فقط برای خطاهای transient و با backoff محدود؛
- cancel باید cooperative باشد و منابع را آزاد کند؛
- job پس از restart worker قابل بازیابی باشد؛
- هیچ وضعیت READY/EXPORTED بدون فایل نهایی، checksum و QC معتبر صادر نشود.

## 6. انتقال فایل و تاب‌آوری
- آپلود قطعه‌ای با session ID، offset/part number و checksum هر قطعه؛
- finalize فقط پس از تطبیق اندازه و hash کل؛
- resume پس از قطع اینترنت یا بسته‌شدن برنامه؛
- دانلود به فایل موقت، بررسی hash و سپس atomic rename؛
- محدودیت حجم، MIME sniffing، ضد path traversal و اسکن فایل ورودی؛
- حذف cache قابل بازتولید، نه حذف اصل پروژه یا master؛
- مدیریت فضای کم با هشدار و توقف امن؛
- فایل‌های ناقص در UI به‌عنوان خروجی موفق نمایش داده نشوند.

## 7. کارگردان تطبیقی و بودجه کیفیت
برای هر shot امتیاز پیچیدگی و اهمیت تعیین شود:
- اهمیت روایی؛
- حضور چهره/شخصیت اصلی؛
- حرکت پیچیده؛
- جزئیات معماری/محیط؛
- حساسیت تداوم؛
- مدت و نقش نما.
سپس profile اقتصادی/متعادل/سینمایی به پارامترهای واقعی تبدیل شود: resolution، frame count، sampling steps، مدل، upscale و بودجه GPU. هر تغییر profile باید قبل از شروع قابل مشاهده باشد.

**نوآوری کلیدی:** رندر مبتنی بر گراف وابستگی و fingerprint دارایی. اگر فقط صدای یک صحنه تغییر کند، تصویر آن صحنه دوباره تولید نشود؛ اگر لباس یک شخصیت تغییر کند، فقط نماهای وابسته به آن asset invalid شوند. این روش هزینه و زمان تولید سریال را کاهش می‌دهد.

## 8. فشرده‌سازی و اجرای روی گوشی
- Master weights در BF16/FP16؛ FP8/INT8 فقط برای مدل/سخت‌افزار پشتیبان؛ INT4 پس از آزمون کیفیت؛
- تقطیر teacher→student، step distillation و pruning ساختاری با fine-tuning؛
- attention بهینه، tiled VAE، chunked temporal processing و cache؛
- مدل‌های کوچک بر اساس کلاس دستگاه، نه یک مدل یکسان برای همه؛
- بنچمارک cold start، warm latency، RAM peak، thermal throttling، battery drain و کیفیت؛
- fallback به storyboard/animatic/render محلی در صورت ناتوانی دستگاه؛
- تولید ویدئوی مولد روی گوشی فقط وقتی capability واقعی مدل و سخت‌افزار تأیید شده باشد.

## 9. صدا و زبان
- فارسی، عربی و انگلیسی از ابتدا در schema پشتیبانی شوند؛ زبان‌های بعدی از طریق manifest اضافه شوند.
- pronunciation lexicon برای نام‌ها، واژه‌های فنی، اعداد و نام‌های تاریخی؛
- speaker identity به‌صورت شناسه پروژه‌ای و مجاز، نه تقلید صدای اشخاص واقعی بدون رضایت؛
- تفکیک narration/dialogue/music/SFX/ambience؛
- ducking، loudness، peak limiter، fade و sync دقیق؛
- بررسی lip-sync فقط برای مدل‌های واقعاً پشتیبان؛
- موسیقی تولیدی باید اصیل یا دارای مجوز قابل ثبت باشد.

## 10. حقوق، ایمنی و حریم خصوصی
- رضایت ثبت‌شده برای چهره/صدای افراد واقعی؛
- مجوز جدا برای مدل، وزن، LoRA، داده آموزش و دارایی ورودی؛
- provenance برای هر asset؛
- عدم استفاده از پروژه خصوصی برای آموزش بدون opt-in صریح؛
- تنظیم retention، حذف پروژه و خروجی، export و audit؛
- رمزگذاری در انتقال و ذخیره، جداسازی tenant و least privilege؛
- تأیید انسانی برای انتشار عمومی و محتوای حساس؛
- ثبت watermark/provenance در صورت نیاز محصول/قانون و بدون تخریب خروجی.

## 11. امنیت و کنترل عملیاتی
- TLS اجباری، token کوتاه‌عمر، refresh rotation و revoke؛
- امضای درخواست/asset manifest و جلوگیری از replay؛
- secrets خارج از کد و APK؛
- کنترل SSRF و منع URL دلخواه worker؛
- sandbox برای پردازش فایل‌های ناشناس؛
- سقف منابع و زمان هر job؛
- rate limiting، abuse detection و audit log غیرقابل‌دستکاری؛
- backup restore drills، disaster recovery و incident response؛
- عدم تسريب prompt/asset به logها؛ شناسه‌ها و metadata حداقلی.

## 12. مشاهده‌پذیری و اقتصاد
شاخص‌های محصول:
- زمان از submit تا preview و master؛
- زمان انتظار صف و زمان GPU؛
- نرخ موفقیت job و درصد نماهای نیازمند rerender؛
- هزینه محاسباتی هر ثانیه و هر دقیقه خروجی پذیرفته‌شده؛
- GPU utilization و VRAM peak؛
- اندازه asset cache و نرخ reuse؛
- درصد خروجی‌های QC-pass؛
- crash-free sessions و موفقیت resume؛
- رضایت ویرایشگر و تعداد اصلاح دستی هر دقیقه فیلم.
خرید سخت‌افزار بر اساس cost per accepted minute و بار هم‌زمان واقعی باشد، نه FLOPS اسمی.

## 13. آزمون و معیار پذیرش
### واحد و قرارداد
- schema compatibility و version negotiation؛
- state transition tests؛
- idempotency/retry/cancel/resume؛
- hash mismatch و partial upload؛
- authorization و tenant isolation؛
- manifest/license validation.

### رسانه
- decode کامل MP4 تا آخرین فریم؛
- trackهای ویدئو/صوت مطابق درخواست؛
- fps، resolution، duration و aspect ratio؛
- audio/video sync و loudness/peak؛
- تشخیص black frame، freeze، corruption و frame duplication؛
- subtitle timing و UTF-8/RTL؛
- checksum و بازگشایی مجدد پروژه.

### تداوم
- ۲۰ سناریوی ثابت فارسی/انگلیسی؛
- حداقل ۱۰ نما و ۳ صحنه متوالی با شخصیت/لباس/مکان ثابت؛
- مقایسه انسانی و metricهای کمکی؛
- ثبت failure و rerender فقط برای نماهای معیوب.

### تاب‌آوری و بار
- airplane mode، تغییر شبکه، قطع و وصل؛
- kill/restart برنامه و worker؛
- storage full، corrupt model، failed download؛
- concurrency آزمایشی ۱، ۱۰ و ۵۰ کاربر؛
- بازیابی backup و rotation کلیدها.

انتشار تنها وقتی مجاز است که تمام دروازه‌های مرتبط سبز باشند؛ آزمون CI جای تست روی گوشی و GPU واقعی را نمی‌گیرد.

## 14. نقشه اجرای مرحله‌ای
### مرحله A — قرارداد مشترک
OpenAPI، schema نسخه‌دار، job state machine، capability manifest و تست قرارداد. هیچ backend provider در این مرحله فرض نمی‌شود.

### مرحله B — خروجی محلی قابل اثبات
Renderer محلی چندلایه، حرکت keyframe، صدا، TTS fallback شفاف، MP4 decode validation، پروژه قابل بازیابی.

### مرحله C — استودیوی کارگردانی
Planner ارتقایافته، Story Bible، shot list، storyboard، animatic و تأیید نسخه‌دار.

### مرحله D — سرور ایرانی آزمایشی
یک GPU node، orchestrator، queue، storage، model registry و یک worker open-weight با health/benchmark.

### مرحله E — همگام‌سازی Edge/Cloud
upload/download resumable، job events، cancel/retry، router و private-only.

### مرحله F — مدل‌های تخصصی
تصویر، ویدئو، TTS، lip-sync، موسیقی و QC؛ هر کدام adapter و معیار پذیرش مستقل.

### مرحله G — بهینه‌سازی
quantization، distillation، pruning، cache، incremental render و device profiles.

### مرحله H — تولید سریال
Scene Memory، continuity graph، episode bible، multilingual dubbing و نسخه‌گذاری فصل/قسمت.

### مرحله I — انتشار حرفه‌ای
امنیت، privacy, load، recovery، accessibility، telemetry، مستندات و release gate.

## 15. محدوده‌ای که نباید با ادعای کاذب اشتباه شود
- Planner متنی ≠ موتور تولید تصویر.
- TTS سیستم Android ≠ موتور صدای عصبی مستقل.
- مونتاژ عکس‌ها در MP4 ≠ text-to-video.
- سرور تعریف‌شده در سند ≠ سرور provision شده.
- مدل open-weight ≠ مجوز تجاری قطعی.
- CI سبز ≠ اثبات کیفیت GPU یا سازگاری همه گوشی‌ها.
- «اولین در جهان» ≠ ادعای قابل بیان بدون تحقیق رقابتی و حقوقی.

**تعریف تکمیل:** هر قابلیت فقط پس از پیاده‌سازی، تست خودکار، تست دستگاه/سرور، ثبت evidence و عبور از معیار پذیرش، در داشبورد محصول «فعال و تکمیل‌شده» نشان داده شود.

## 16. دفتر ثبت پیاده‌سازی و مرز تحویل (بازبینی 2026-12-23)

### موجود در شاخه توسعه
- قرارداد job نسخه‌دار و state machine با اعتبارسنجی ورودی، نسبت تصویر، hash دارایی و ممنوعیت ارسال پروژه PRIVATE_ONLY؛
- router محلی/سروری با بررسی زبان، ابعاد، مدت، مجوز، نصب مدل، RAM، فضای ذخیره، دما، شبکه و رضایت؛
- Story Bible و continuity metadata validator با fingerprint پایدار؛
- planner سناریو و برنامه صحنه در UI استودیو؛
- حرکت Ken Burns پویا برای تصاویر ثابت با Media3 Transformer؛
- TTS از طریق موتور نصب‌شده Android، انتخاب فایل صوتی و MP4 export؛
- بررسی ساختار MP4 پس از export با MediaExtractor؛
- کلاینت پایه HTTPS برای capabilities و ایجاد/خواندن/لغو job با bearer token تزریقی و cancellation.

### هنوز در این شاخه تحویل نهایی نیست
- اتصال واقعی planner به Story Bible ذخیره‌شده در Room/DataStore و timeline قابل بازیابی؛
- upload قطعه‌ای resumable، دریافت رویدادهای SSE و همگام‌سازی offline outbox در کلاینت؛
- preview داخل برنامه و ویرایش واقعی هر نما، لایه، transition و زیرنویس؛
- مدل مولد محلی تصویر/ویدئو و TTS فارسی مستقل؛
- backend عملیاتی، دیتابیس/صف پایدار، object storage و worker GPU در دیتاسنتر ایران؛
- اجرای مدل‌های open-weight و ثبت مجوز/نسخه/hash/benchmark؛
- تست روی دستگاه‌های فیزیکی، آزمون بار و آزمون بازیابی انتها‌به‌انتها.

### قاعده گزارش وضعیت
وجود قرارداد، رابط یا سند به‌معنی اجرای واقعی قابلیت نیست. وضعیت هر قابلیت باید جداگانه با شواهد build، unit/instrumentation tests، تست دستگاه یا تست سرور ثبت شود. هیچ مرحله‌ای صرفاً با نوشتن مستندات «تکمیل» اعلام نمی‌شود.
