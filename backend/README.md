# Sazehban Backend

This is the first executable backend slice, not a declaration that the entire
organizational AI product is production-complete.

## Implemented
- FastAPI application with liveness and fail-closed readiness endpoints.
- One-time organization bootstrap protected by a constant-time compared secret.
- Argon2id password hashing and short-lived HS256 access tokens.
- Per-request active-membership lookup and database-backed permission checks.
- Tenant context set with transaction-local `app.organization_id` for PostgreSQL RLS.
- Conversation create/list/history APIs and idempotent asynchronous chat enqueue.
- Durable PostgreSQL queue with `FOR UPDATE SKIP LOCKED`, lease recovery,
  bounded retries and backoff.
- OpenAI-compatible text/code adapter for external APIs and self-hosted Qwen/vLLM/SGLang endpoints; local inference is independently enabled and does not require an external API key.
- Engine usage metadata and append-only audit events.
- Safe engine-status endpoint and permission-gated paginated audit history.
- Offline image-to-video generation through locally installed SDXL and Stable Video Diffusion model weights; no external API key or remote inference is used.
- Sales and inventory APIs: customers, products, warehouses, stock receipts,
  draft invoices, independently approved invoice issuance, stock depletion and
  daily/monthly sales reporting.
- Double-entry accounting API: chart of accounts, balanced draft journals,
  independent approval/posting, trial balance and profit-and-loss reporting.
- Organization role creation, permission-subset enforcement, member listing,
  role replacement, member deactivation and one-time invitations.
- Invitation tokens are random, stored only as SHA-256 digests, expire after
  72 hours and are accepted once; no email is sent by this MVP.

## API
- `GET /health/live`
- `GET /health/ready`
- `POST /api/v1/auth/bootstrap` (one time; requires `X-Bootstrap-Token`)
- `POST /api/v1/auth/login`
- `GET /api/v1/auth/me`
- `GET/POST /api/v1/conversations`
- `GET /api/v1/conversations/{conversation_id}/messages`
- `POST /api/v1/ai/chat` (202; returns a queue job ID)
- `GET /api/v1/jobs/{job_id}`
- `GET /api/v1/engines` (safe provider status; no secret values)
- `POST /api/v1/media/video/jobs` (202; enqueue tenant-scoped local GPU render with idempotency key)
- `GET /api/v1/media/video/jobs/{job_id}` (progress, terminal state and checksum metadata)
- `GET /api/v1/media/video/jobs/{job_id}/download` (authenticated MP4 download)
- `GET /api/v1/audit?limit=50&before_id=...` (permission-gated audit history)
- `GET /api/v1/accounting/accounts`, `POST /api/v1/accounting/accounts`
- `POST /api/v1/accounting/journal-entries`, `GET /api/v1/accounting/journal-entries`
- `POST /api/v1/accounting/journal-entries/{id}/post` (requires independent `accounting.approve`)
- `GET /api/v1/accounting/reports/trial-balance?currency_code=EUR`
- `GET /api/v1/accounting/reports/profit-and-loss?date_from=YYYY-MM-DD&date_to=YYYY-MM-DD&currency_code=EUR`
- `GET/POST /api/v1/sales/customers`, `GET/POST /api/v1/sales/products`
- `GET/POST /api/v1/sales/warehouses`
- `POST /api/v1/sales/stock/receipts`, `GET /api/v1/sales/stock`
- `POST /api/v1/sales/invoices` (draft), `POST /api/v1/sales/invoices/{id}/issue` (independent approval)
- `GET /api/v1/sales/invoices`, `GET /api/v1/sales/invoices/{id}`
- `GET /api/v1/sales/reports/sales?date_from=YYYY-MM-DD&date_to=YYYY-MM-DD&period=day|month`
- `GET/POST /api/v1/organization/roles`
- `GET /api/v1/organization/members`
- `POST /api/v1/organization/invitations` (returns a one-time bearer token)
- `POST /api/v1/organization/invitations/accept`
- `PUT /api/v1/organization/members/{user_id}/roles`
- `POST /api/v1/organization/members/{user_id}/deactivate`

## Run with Docker Compose
1. Copy `.env.example` to `.env`. Generate the two database passwords
   independently with `openssl rand -hex 32` (hex avoids URL-encoding issues),
   and replace every placeholder. Never commit `.env`.
2. For CPU-only chat deployment, run `docker compose up --build -d` from this directory. This starts PostgreSQL, role bootstrap, ordered migrations, API and chat worker; it does not start or require an NVIDIA GPU.
3. Put a TLS reverse proxy in front of the API. Compose binds API and PostgreSQL
   ports to loopback; do not expose plain HTTP publicly.
4. Call `POST /api/v1/auth/bootstrap` once with `X-Bootstrap-Token`, then
   remove `SAZEHBAN_BOOTSTRAP_TOKEN` from the environment and restart API/worker.
5. Only after configuring an approved, reachable OpenAI-compatible provider in the protected `.env`, setting its secret API key, and explicitly enabling external processing, verify `GET /api/v1/engines` reports a live text provider. A healthy API without a provider is not AI chat readiness.

PostgreSQL data is stored in the named volume. Use an encrypted, tested backup
procedure. Compose is a single-host MVP deployment, not a high-availability
or multi-region topology.

## Iran-accessible hosted text provider example (optional)

For a provider that exposes an OpenAI-compatible API, the adapter can use a
server-side gateway without installing a GPU on the Sazehban API host. One
candidate to evaluate from Iran is ServerNet AI Gateway:

- Base URL: `https://servernet.cloud/v1`
- First inspect the live model catalog from the server environment:
  `curl --fail --silent --show-error -H "Authorization: Bearer $SAZEHBAN_PRIMARY_API_KEY" https://servernet.cloud/v1/models`
- Copy an exact available `id` from the returned `data` array into the
  provider's `model` field. Do not guess or hardcode a model name from an
  advertisement or an old example.
- Configure `SAZEHBAN_AI_PROVIDERS` with that exact model ID and
  `api_key_env=SAZEHBAN_PRIMARY_API_KEY`; set the secret only in the server
  environment. Then explicitly set `SAZEHBAN_EXTERNAL_AI_ENABLED=true`.
- Call authenticated `GET /api/v1/engines`. The backend performs a bounded
  live `/models` probe and reports ready only if the exact configured model
  appears in the live catalog.

This is configuration guidance, not a claim that a ServerNet account, credit,
API key, model availability, or live inference has been activated or tested.
Review current pricing, data handling terms and budget limits before enabling
billable requests. Do not put an API key in Git, an Android build, or client
logs.

## Run locally
1. Create PostgreSQL 16 database and apply SQL files in lexical order:
   `psql "$MIGRATOR_DATABASE_URL" -v ON_ERROR_STOP=1 -f migrations/0001_platform_ai.sql`
   through `0008_worker_heartbeats.sql`.
2. Run `deploy/create_app_role.sql` as migration administrator. The runtime
   role must not own tables, be superuser, or have BYPASSRLS.
3. Copy `.env.example` to a protected environment file. For a CPU-only host,
   configure a hosted OpenAI-compatible endpoint using `provider_type=external`,
   set `SAZEHBAN_EXTERNAL_AI_ENABLED=true` only after the organization approves
   the provider and data-processing terms, and provide its API key through the
   named environment variable. External endpoints must use HTTPS. A self-hosted
   `provider_type=self_hosted` endpoint is optional and requires a separately
   reachable inference host; it is not supplied by this repository.
4. Install: `pip install -e ".[dev,media]"` on the CUDA media worker; install only `.[dev]` on the API/chat host.
5. Start API: `uvicorn app.main:app --host 0.0.0.0 --port 8000`.
6. Start the chat worker: `python -m app.worker`.
7. Provision local weights using `bash scripts/install_diffusion_models.sh`, `bash scripts/install_persian_piper_voice.sh`, and `bash scripts/install_storyboard_model.sh`; review and accept each model license first.\n8. Start the GPU media worker on a CUDA host: `python -m app.media_worker`.
9. Verify the complete local media stack with `docker compose --profile gpu exec media-worker bash scripts/verify_media_stack.sh`.\n10. Call bootstrap exactly once using the bootstrap header; then disable
   `SAZEHBAN_BOOTSTRAP_TOKEN` and restart the API.

The queue uses PostgreSQL in this slice. This avoids a Redis dependency while
preserving a worker boundary; Redis can be introduced behind the queue interface
when throughput requires it.

## Important limits
- External provider calls are disabled by default. A CPU-only deployment can run the API, PostgreSQL queue and chat worker without an NVIDIA GPU, but it still needs a reachable, approved hosted text-inference endpoint to generate AI answers. The repository does not include provider credentials or a hosted model. A configured provider is not considered usable by the Android client until its OpenAI-compatible `/models` endpoint passes a bounded live connectivity probe. Self-hosted text/code inference is optional and requires a separately provisioned reachable inference endpoint and model weights.
- The local diffusion engine uses SDXL to create keyframes and Stable Video Diffusion to animate them. The CPU chat worker and CUDA media worker are separate; start the latter with Compose profile `gpu`. Install optional dependencies with `pip install -e ".[media]"`, install FFmpeg with libx264, and place compatible model weights on the server. Set `SAZEHBAN_IMAGE_MODEL_PATH` and `SAZEHBAN_VIDEO_MODEL_PATH` to those local directories. The inference path is offline-only and requires an NVIDIA CUDA GPU. The pipeline plans 3–5 shots, generates one SDXL keyframe per shot, animates each with Stable Video Diffusion, assembles the requested duration, adds an original locally synthesized ambient score, and can draft Persian narration with the local instruct model before mixing one or more Piper character voices, then exports an MP4. The PostgreSQL queue stores tenant-scoped job state and retry metadata; a dedicated CUDA worker renews its lease during inference and writes MP4 files atomically to the shared media volume. The API serves only authenticated, tenant-checked downloads and exposes a SHA-256 checksum. Original ambient music is generated locally. Persian narration can be drafted by the local Qwen instruct model and synthesized by local Piper ONNX voices. Install the models with the scripts in `MEDIA_MODELS.md`, set `SAZEHBAN_TTS_MODEL_PATH` and `SAZEHBAN_STORY_MODEL_PATH`, and optionally configure `SAZEHBAN_TTS_VOICE_MAP` for named characters.
- Cost estimates are preflight estimates. Actual provider usage is checked
  against the hard request cap after the response; a provider that bills beyond
  the cap is audited and its result is not returned.
- Chat prompts and responses are stored in the organization's PostgreSQL
  database. Use encrypted disks/backups and restrict database access.
- Invitation tokens are returned once to the authorized administrator for
  delivery through an approved channel; email/SMS delivery, password reset,
  refresh/revocation, MFA and production key rotation remain future work.
- Membership administration cannot grant permissions the acting administrator
  does not already hold; system owner roles cannot be assigned or edited.
- Sales invoice drafts do not reserve stock. Stock is checked under transaction
  locks at issue time; the issue transaction writes append-only stock movements.
  Issued invoices and stock movements are immutable. Payment/credit-note,
  returns, transfers, adjustments and stock valuation are not implemented yet.
- This is not yet a full receivables/payables settlement, bank reconciliation,
  tax reporting or accounting-period close module.
- The worker is at-least-once. The adapter sends the durable job ID as an
  `Idempotency-Key` header, but providers may ignore that header; a crash after
  provider execution can therefore still cause a duplicate billable call unless
  the selected provider explicitly documents and honors idempotency.
- The application role is deliberately separate from the migration owner.
  Readiness remains false until all migrations through 0008 are applied.
- Do not expose `/docs` publicly. API docs are disabled by default.
