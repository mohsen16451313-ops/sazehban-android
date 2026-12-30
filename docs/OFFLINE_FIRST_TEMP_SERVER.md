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

The new DualServerTopology.kt defines separately validated Iranian business and foreign AI HTTPS endpoints, atomic storage of the two endpoint URLs in private app preferences, workload-specific routing, local-device fallback, and no cross-role fallback.

The existing ServerConnection.kt endpoint and health probe remain a legacy single-endpoint compatibility path. They do not prove that either server is deployed or that API synchronization is active.

## API and security requirements

Both servers must use HTTPS, separate credentials, short-lived scoped access tokens, server-side organization authorization, request size limits, rate limits, structured audit logs, and secret rotation. Never put tokens, passwords, query parameters, or credentials in a base URL or APK source.

The business API must enforce organization/project scoping on every read and write. The AI API must authenticate each job, validate allowed task types and payload sizes, isolate jobs by tenant, and return a job ID plus status and output metadata. Output files must be verified by SHA-256 before being accepted locally.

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

Implemented in this change: dual endpoint configuration model, HTTPS validation through the existing ServerEndpoint, deterministic workload routing, local fallback, and unit tests for role isolation/offline behavior.

Not implemented by this change: deployed Iranian or foreign servers, credentials, authentication, business API, remote AI provider, actual sync transport, remote database, remote object storage, production backups, and device-to-server end-to-end tests. Do not describe the servers as connected until these are deployed and tested.
