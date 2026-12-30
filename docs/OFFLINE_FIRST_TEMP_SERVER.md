# Sazehban offline-first and temporary server architecture

## Product rule

The Android app remains usable when the network or temporary server is unavailable.
Room is the local source of truth for the device. Remote sync is an optional transport,
not a prerequisite for opening projects, recording costs, or using installed local AI
models. A remote server must never silently replace or erase local records.

## Environments

- `OFFLINE_ONLY`: no remote calls.
- `OFFLINE_FIRST` (default): read/write locally first; attempt remote sync only when
  an endpoint is configured and network is available.
- `SERVER_PREFERRED`: remote work may be attempted when available, but local storage
  remains enabled as the offline fallback.

The client routing policy is implemented in
`app/src/main/java/ir/sazehban/app/sync/ServerConnection.kt`.
A server URL can be stored in the app's private preferences under
`sazehban_server/base_url`; the mode is stored under
`sazehban_server/execution_mode`. No endpoint is hard-coded into the APK.

Only HTTPS endpoints are accepted by default. HTTP is accepted only for loopback
addresses when explicitly enabled by a developer/test caller. Never put credentials,
tokens, query parameters, or secrets in the base URL.

## Temporary server requirements

The temporary host is for integration and multi-device testing, not production data.
It must provide:
- HTTPS and a stable hostname;
- PostgreSQL with persistent volume/backups (or a separately managed database);
- authenticated API, organization/project scoping, role checks and audit events;
- health endpoint `GET /health`;
- versioned API contract and idempotent sync operations;
- exportable database and file storage, with documented restore procedure.

The current Android health client only probes `GET /health`. It does not implement
authentication, upload, download, conflict resolution, or production synchronization.
Those features must not be presented as connected until their API and end-to-end tests
exist.

## Sync safety contract

1. Local writes commit to Room before any network request.
2. Pending mutations are represented by the existing `sync_outbox` records.
3. Every mutation sent remotely must carry its stable idempotency key and entity version.
4. The server must scope every read/write to authenticated organization membership.
5. A network failure leaves local data intact and the mutation pending/retryable.
6. Version conflicts are surfaced; never use last-write-wins for financial records.
7. Files are uploaded by content hash and verified after transfer.
8. Backups are encrypted, exportable and restorable without the original provider.

## Migration to an Iranian production server

Keep the API contract, database schema, object-storage interface and client data model
provider-neutral. Migration is performed by exporting a consistent database snapshot
and file manifest, importing them into the Iranian host, verifying counts and hashes,
then changing the configured base URL. Do not delete the temporary environment until
restore and reconciliation tests pass.

## Acceptance gates

- Offline create/read/update still works with airplane mode enabled.
- Turning the temporary server off does not lose local records.
- Replaying the same outbox item does not create duplicates.
- Cross-organization reads and writes are rejected server-side.
- Conflicting edits to financial data are detected and preserved for review.
- A backup is restored into a clean environment and verified.
- The same checks pass after switching the base URL to the future Iranian host.

## Current implementation boundary

Implemented: replaceable endpoint parsing, safe HTTPS validation, offline-first routing
decision, and a lightweight health probe. Not yet implemented: a deployed temporary
server, credentials/authentication, API sync transport, server database schema,
conflict UI, remote file storage, and a real multi-device end-to-end test.
