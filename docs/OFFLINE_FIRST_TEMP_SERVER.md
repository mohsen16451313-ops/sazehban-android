# Sazehban offline-first dual-server architecture

## Non-negotiable product rules

- The Android app remains usable when either or both servers are unavailable.
- Room on the device remains the immediate local source of truth for app reads and local writes.
- Neither remote server may silently replace, erase, or overwrite local records.
- The Iranian and foreign servers have separate responsibilities and separate API credentials.
- No automatic cross-role fallback is allowed: business records must not be sent to the foreign AI server, and AI/media jobs must not be sent to the Iranian business server.
- Remote AI processing must receive only the minimum user-approved input required for the task. Financial ledgers, identity documents, bank details, access tokens, and unrelated project records must not be forwarded as incidental context.

## Topology

### Android device
- Room database and local files.
- Local AI/model execution when a compatible model is installed.
- Persistent outbox for business mutations.
- WorkManager retries when connectivity returns.
- Local UI remains usable regardless of remote health.

### Iranian business server
Reserved for authenticated business API, organization/project membership, employee roles and authorization, project/inventory/accounting/operational data synchronization, PostgreSQL with persistent storage, audit events, encrypted backups and restore operations.

### Foreign AI/compute server
Reserved for explicitly requested AI text inference, image generation, video/media rendering and other approved high-compute jobs. It is not the business database or authoritative store for financial/project records. Use short-lived job identifiers, scoped tokens, payload minimization, retention limits, and verified output hashes. Do not send sensitive records unless a separate, explicit, documented workflow and authorization exists.

## Client routing contract

The client implementation now includes:
- `DualServerTopology.kt`: separately validated Iranian business and foreign AI HTTPS endpoints, atomic storage of endpoint URLs, workload-specific routing, local-device fallback, and no cross-role fallback.
- `ServerCredentialStore.kt`: separate Android Keystore AES-GCM keys for the Iranian business token and foreign AI token. Tokens are encrypted in app-private preferences and are not embedded in source or endpoint URLs.
- `BusinessSyncWorker.kt` and `BusinessSyncScheduler.kt`: organization-scoped unique WorkManager delivery of local outbox mutations to the Iranian API, idempotency headers, retry handling, and HTTP 409 conflict preservation.
- `SazehbanLocalRepository.enqueueChangeAndSchedule(...)`: local persistence happens before scheduling remote delivery; when no Iranian endpoint is configured, the durable local outbox item remains pending.
- `ForeignAiJobClient.kt`: explicit prompt-only submission to the foreign API, job polling, and output download to app-private storage with a byte limit and SHA-256 verification.
- `SyncOutboxDao.recoverInterruptedForOrganization(...)`: recovers SENDING rows after process interruption. The WorkManager unique-work key must remain organization-scoped.

The existing `ServerConnection.kt` endpoint and health probe remain a legacy single-endpoint compatibility path. They do not prove that either server is deployed. The two new clients require the server contracts below and still need end-to-end testing against deployed services.

## API and security requirements

Both servers must use HTTPS, separate credentials, short-lived scoped access tokens, server-side organization authorization, request size limits, rate limits, structured audit logs, and secret rotation. Never put tokens, passwords, query parameters, or credentials in a base URL or APK source.

### Business API contract used by the Android client

- `POST /v1/sync/changes`
- Headers: `Authorization: Bearer <scoped-token>`, `Idempotency-Key: <stable-key>`
- JSON body: `id`, `organizationId`, `projectId`, `entityType`, `entityId`, `operation`, `payload`, `baseVersion`, `idempotencyKey`, `createdAt`.
- Return `2xx { "accepted": true }` only after durable commit.
- Return `409` for a version conflict; the Android client preserves it as CONFLICT for manual review.
- Return `401/403` for invalid or unauthorized credentials. Other 4xx responses are not automatically retried; 408/425/429/5xx and network failures are retried.

The server must enforce organization/project scoping on every read and write and bind each idempotency key to the exact logical payload. It must reject reuse of the same key with a different payload.

### Foreign AI API contract used by the Android client

- `POST /v1/jobs` with `requestId`, `jobType` (TEXT, IMAGE, VIDEO, AUDIO), and the explicitly selected `prompt`; the same request ID is sent as the idempotency key.
- Return `{ "jobId": "...", "state": "QUEUED" }`.
- `GET /v1/jobs/{jobId}` returns `state`, `outputMimeType`, `outputSha256`, and `outputBytes`.
- `GET /v1/jobs/{jobId}/output` streams the result. The Android client enforces a byte limit and verifies SHA-256 before atomically publishing the app-private file.

The AI server must authenticate each job, validate allowed task types and payload sizes, isolate jobs by tenant, enforce retention limits, and never treat itself as the business database. The Android client currently does not upload project files or fetch arbitrary output URLs.

For sensitive service-to-service authentication, consider OAuth 2.0 scoped tokens and, where supported, mutual TLS. A public Android app must not contain a shared server-wide secret.

## Business synchronization contract

1. Commit user changes locally before network work.
2. Enqueue durable mutations with stable idempotency keys and entity base versions.
3. Send business mutations only to the Iranian business API.
4. Retry transient errors with bounded exponential backoff and jitter.
5. The server must make idempotency keys unique within the authenticated tenant and reject key reuse with a different logical payload.
6. Financial conflicts must be preserved and shown for review; never resolve them with last-write-wins.
7. Mark outbox items synced only after the server confirms durable acceptance.
8. Keep a recoverable, encrypted backup and test restoration into a clean environment.

## AI/media job contract

1. Keep local execution available as a fallback where a compatible local engine exists.
2. Route AI/media jobs only to the configured foreign compute endpoint.
3. Do not forward business sync outbox records to the AI server.
4. Send only the prompt, selected references and minimum context needed for the requested job.
5. Require explicit user action before transmitting private project material.
6. Track job ID, state, model/provider, timestamps, output MIME type, byte count and SHA-256.
7. Download output to a temporary file, verify type/size/hash, then atomically publish it to app-private storage.
8. A failed remote job must not delete local inputs or completed outputs.

## Temporary deployment and migration

The temporary hosts are integration environments, not production. Before real business data is used, require TLS, authentication, persistent storage, backups, tenant isolation, monitoring, and a tested restore procedure.

Keep API schemas, database migrations, object-storage interfaces and client models provider-neutral. Moving from temporary to Iranian production infrastructure must be an export/import and endpoint-change operation:
- export a consistent database snapshot and file manifest;
- import into the destination;
- compare record counts and file hashes;
- run organization-isolation and restore tests;
- switch the configured endpoint;
- retain the old environment until reconciliation is verified.

## Acceptance gates

- Airplane-mode create/read/update works for supported local workflows.
- Disabling the Iranian server leaves local business data and pending outbox items intact.
- Disabling the foreign server does not block business workflows or local AI.
- Business sync routes only to the Iranian endpoint.
- AI/media routes only to the foreign endpoint.
- No endpoint configured means local-only routing.
- Replaying an outbox item does not create duplicates.
- Cross-organization reads and writes are rejected server-side.
- Conflicting financial edits are preserved for review.
- AI requests do not include unrelated financial or identity data.
- Invalid, oversized, or hash-mismatched media outputs are rejected.
- Backup restore is verified on a clean environment.
- All acceptance tests pass after changing the Iranian endpoint to the future production host.

## Current implementation boundary

Implemented in the Android client in this branch: dual endpoint configuration and routing, separate Android Keystore-backed token storage, organization-scoped outbox worker and scheduler, local-first enqueue-and-schedule repository entry point, interrupted-send recovery, foreign AI job submit/status/download client, and SHA-256 output verification. Routing policy unit tests are present.

Still not implemented or proven: deployed Iranian or foreign servers, token issuance and refresh, server-side authentication/authorization, the business API and database, the foreign AI provider and job queue, automatic integration of every existing business write path with the new repository entry point, automatic integration of the AI UI with the remote job client, server backups, and device-to-server end-to-end tests. The WorkManager scheduler must be invoked by each write path; the new wrapper is available but existing feature screens have not all been migrated. Do not describe the servers as connected or the feature as production-ready until both services are deployed and all acceptance gates pass.
