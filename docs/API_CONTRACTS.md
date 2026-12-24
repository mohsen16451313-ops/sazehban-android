# قرارداد API نسخه اول سازه‌بان

Base path: /api/v1

## مکالمه و کارهای پس‌زمینه
POST /chat/messages
Request: conversation_id?, project_id?, message, preferred_task=AUTO, response_mode=NORMAL.
Response: request_id, status, job_id?, message?, selected_engine?, usage?.

GET /jobs/{job_id}
Response: job_id, status, progress, result_ref?, safe_error_code?.

GET /engines
Response: engine_key, task_capabilities, health, priority, enabled, budget_remaining.
این پاسخ هرگز secret یا کلید API را برنمی‌گرداند.

PUT /engines/preferences
Body: ordered engine keys, task-specific priorities, max_cost_minor, max_tokens.
سرور فقط کلیدهایی را می‌پذیرد که به همان سازمان تعلق دارند و مجازند.

POST /engines/credentials
Body: provider_key, secret, allowed_capabilities.
Secret فقط از مسیر TLS و با احراز هویت مدیریتی دریافت و سمت سرور رمزنگاری می‌شود؛ پاسخ فقط credential_id و masked_hint دارد.

## حسابداری
POST /accounting/journals
Body: entry_date, description, lines[] with account_id, debit_minor, credit_minor, currency_code.
Creates a DRAFT only.

POST /accounting/journals/{id}/post
Requires accounting permission and approval policy. Server rechecks account scope,
minimum line count, currency policy and debit/credit equality in one transaction.

GET /accounting/trial-balance?from=&to=
Returns account code/name, opening debit/credit, period debit/credit and closing balance.

## فروش و انبار
POST /sales/invoices creates a draft.
POST /sales/invoices/{id}/issue validates quantities, prices, customer and stock policy,
then atomically posts invoice, journal and stock movements.
GET /sales/reports?period=day|month returns totals with currency grouping.

## ارتقا
POST /upgrade/proposals creates proposal with base_commit, patch reference,
patch_sha256, risk assessment and expiry.
POST /upgrade/proposals/{id}/test queues isolated tests.
GET /upgrade/proposals/{id}/diff returns bounded diff and test report.
POST /upgrade/proposals/{id}/approve requires fresh owner authentication and a signed
approval bound to the exact patch_sha256.
POST /upgrade/proposals/{id}/apply rechecks approval, expiry, patch hash and tests.
POST /upgrade/proposals/{id}/rollback creates a revert commit and audit record.

## الزامات عمومی
- Authentication bearer token and organization membership on every private endpoint.
- Tenant context comes from the verified token, never from a client-supplied organization_id.
- Idempotency-Key required for all mutation endpoints.
- Errors use stable code, safe message and request_id; never expose stack traces or secrets.
- Audit records include actor, organization, action, resource, result and timestamp.
- Webhooks use per-endpoint signing secrets, timestamp tolerance, replay protection and retry IDs.
