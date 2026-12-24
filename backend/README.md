# Sazehban Backend — bootstrap

This directory begins the central backend. It is not a claim that a production
service is already deployed.

Implemented in this slice:
- Provider-neutral task routing with tenant eligibility, priority, cost preflight,
  bounded concurrency, explicit retryable fallback and metadata-only audit events.
- Hash-bound upgrade proposal state machine with sandbox, owner-verifier,
  repository and audit adapter contracts.
- FastAPI liveness/readiness endpoints.
- Unit tests for routing budgets/fallback and upgrade approval/hash integrity.

Not yet implemented:
- PostgreSQL persistence, migrations, tenant Row-Level Security and backups.
- Production authentication, RBAC and cryptographic owner approval.
- Redis-backed durable queue and worker deployment.
- Real provider adapters and encrypted credential vault.
- Isolated container sandbox implementation and Git hosting adapter.
- Accounting, inventory and sales endpoints.

The readiness endpoint intentionally reports bootstrap-only until database and
queue adapters are configured. Never expose provider credentials to Android.
