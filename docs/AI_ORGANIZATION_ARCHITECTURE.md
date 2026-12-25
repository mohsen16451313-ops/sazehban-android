# معماری هسته هوش مصنوعی شخصی/سازمانی سازه‌بان

## اصول معماری
1. اپلیکیشن فعلی Android/Kotlin حفظ می‌شود؛ Backend مرکزی مسئول هویت، سازمان، مجوز، کلیدهای API، صف و عملیات حساس است.
2. Backend در MVP یک سرویس FastAPI ماژولار است؛ شکستن زودهنگام آن به microservice هزینه عملیاتی غیرضروری دارد.
3. هر داده سازمانی با organization_id محدود می‌شود. مجوز UI جایگزین مجوز سرور نیست.
4. موتورهای متن و کدنویسی از طریق Adapter مستقل ثبت می‌شوند؛ ارائه‌دهنده‌های self-hosted و خارجی سیاست فعال‌سازی جدا دارند و خاموش‌بودن پردازش خارجی مانع استفاده از مدل داخلی نیست.
5. مدل زبانی مرجع محاسبات مالی نیست؛ محاسبات قطعی و آزمون‌پذیر انجام می‌شوند.
6. کلیدهای API فقط در Backend و به‌صورت رمزنگاری‌شده نگهداری می‌شوند.
7. هزینه پیش‌بینی‌شده پیش از اجرا کنترل می‌شود؛ هزینه واقعی و توکن‌ها پس از اجرا ثبت می‌شوند.
8. Fallback فقط برای خطاهای موقت است؛ خطای مجوز، اعتبارسنجی و سقف هزینه نباید دور زده شود.
9. ارتقای هسته فقط در شاخه ایزوله، با تست و تأیید صریح مالک انجام می‌شود.
10. هر عملیات حساس دارای request_id، idempotency_key، Audit و امکان بازیابی است.

## جریان داده
Android → API Gateway → Authentication/RBAC/Tenant Context → AI Orchestrator
→ Task Classifier → Policy/Budget Gate → Engine Router → Provider Adapter
→ Result Validation → Conversation Store/Audit → Android stream.

عملیات حساس مسیر جدا دارند:
AI proposal → Draft → Human approval → Server authorization
→ Transactional execution → Audit.

## ماژول‌ها
- identity: کاربران، سازمان‌ها، عضویت، نقش و نشست.
- ai: Router، رجیستری Provider، بودجه، اجرای موتور و ارزیابی خروجی.
- conversations: مکالمه، پیام، پیوست، حافظه قابل‌کنترل و سیاست نگهداری.
- jobs: صف پایدار، retry، idempotency، cancellation و progress.
- accounting: سرفصل، سند روزنامه، ردیف بدهکار/بستانکار، دریافتنی و پرداختنی.
- sales: مشتری، محصول، فاکتور، ردیف فاکتور و مالیات.
- inventory: انبار، گردش ورود/خروج، رزرو و مغایرت.
- integrations: REST، Webhook امضاشده، connector registry و secret vault.
- upgrades: پیشنهاد، hash patch، sandbox، test report، approval، apply و rollback.
- audit: ثبت رویدادهای امنیتی و عملیاتی.

## مدل داده اصلی
organizations, users, memberships, roles, permissions, conversations, messages,
engine_providers, engine_runs, background_jobs, accounts, journal_entries,
journal_lines, customers, products, warehouses, sales_invoices,
sales_invoice_lines, stock_movements, upgrade_proposals, upgrade_approvals,
audit_logs, webhook_endpoints, webhook_deliveries.

قواعد:
- کلیدهای اصلی UUID و زمان‌ها UTC.
- تمام مبلغ‌ها عدد صحیح در واحد پول مشخص؛ هرگز float.
- تمام جدول‌های tenant-owned دارای organization_id.
- سند حسابداری فقط با مجموع بدهکار = مجموع بستانکار POST شود.
- فاکتور قطعی، گردش انبار و سند مالی مرتبط را اتمیک ایجاد کند.
- رکورد مالی قطعی حذف نشود؛ اصلاح با سند معکوس.
- موجودی از گردش‌های قطعی استخراج شود، نه ویرایش مستقیم مانده.
- عملیات تغییردهنده با idempotency key یکتا باشد.

## قراردادهای API
POST /api/v1/chat/messages
GET /api/v1/jobs/{job_id}
GET /api/v1/engines
PUT /api/v1/engines/preferences
POST /api/v1/engines/credentials
GET /api/v1/conversations
POST /api/v1/accounting/journals
POST /api/v1/accounting/journals/{id}/post
GET /api/v1/accounting/trial-balance
POST /api/v1/sales/invoices
POST /api/v1/upgrade/proposals
POST /api/v1/upgrade/proposals/{id}/test
POST /api/v1/upgrade/proposals/{id}/approve
POST /api/v1/upgrade/proposals/{id}/apply
POST /api/v1/upgrade/proposals/{id}/rollback
POST /api/v1/webhooks/{connector_key}

برای تمام درخواست‌های تغییردهنده، احراز هویت، scope سازمان، مجوز،
idempotency، اعتبارسنجی payload و Audit اجباری است.

## امنیت ارتقا
- Patch با SHA-256 ثبت می‌شود و تأیید به همان hash متصل است.
- Sandbox باید disposable، بدون شبکه، با سقف CPU/RAM/disk/time و بدون secret باشد.
- تست‌ها روی commit پایه و patch پیشنهادی اجرا می‌شوند.
- مالک باید مجدداً احراز هویت شود و تأیید رمزنگاری‌شده بدهد.
- hash بلافاصله قبل از apply دوباره بررسی می‌شود.
- تغییر فقط روی شاخه ایزوله اعمال می‌شود؛ انتشار به محیط اصلی فرایند جدا دارد.
- Rollback با commit معکوس انجام می‌شود، نه حذف تاریخچه.

## مرزهای فاز اول
فاز اول شامل اتصال چت، Router، صف، تاریخچه، ثبت وضعیت موتور و چارچوب پیشنهاد ارتقا است.
حسابداری و فروش پایه در فاز بعدی ابتدا در Backend و سپس در رابط اندروید عرضه می‌شوند.
تولید رسانه به Provider واقعی و اعتبارنامه معتبر نیاز دارد؛ وجود UI به معنی فعال بودن موتور نیست.
