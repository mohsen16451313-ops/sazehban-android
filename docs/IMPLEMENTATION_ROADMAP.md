# نقشه اجرایی هسته AI سازمانی سازه‌بان

## گام 0 — Backend bootstrap
FastAPI، تست خودکار Python، تنظیمات محیط، مدیریت secret، PostgreSQL،
migration، جداسازی tenant، احراز هویت، RBAC و Audit.

## گام 1 — Chat + Multi-Engine Router
قرارداد درخواست و پاسخ نسخه‌دار، Provider registry، health، اولویت،
هزینه تخمینی/واقعی، token cap، timeout، fallback محدود، صف پایدار و progress Android.

## گام 2 — Upgrade queue
ثبت نیاز و خطاهای تکراری، پیشنهاد patch، branch ایزوله، sandbox بدون شبکه،
گزارش تست، Diff و ریسک، امضای تأیید مالک، apply و rollback.

## گام 3 — Accounting/Sales foundation
Chart of accounts، double-entry journals، trial balance، سود و زیان،
customer/product/invoice، stock movements و آزمون‌های مالی.

## گام 4 — Integrations and media
Credential vault، REST/Webhook امضاشده و retry، Providerهای تصویر/صدا/ویدیو،
بودجه و کنترل کیفیت خروجی.

## معیار پذیرش
- tenant A نتواند رکورد tenant B را بخواند یا تغییر دهد.
- درخواست تکراری عملیات مالی را تکرار نکند.
- هیچ سند نامتوازن ثبت قطعی نشود.
- خطای مجوز با fallback موتور دور زده نشود.
- هیچ Patch بدون تأیید معتبر مالک اعمال نشود.
- تغییر Patch پس از تأیید، تأیید را بی‌اعتبار کند.
- شکست تست، rollback و recovery قابل بازتولید باشد.
