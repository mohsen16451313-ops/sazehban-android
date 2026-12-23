# Sazehban Creative Engine — Orchestration and Scheduling Mathematics v1

## 1. Product and architecture invariant

Sazehban has one user-facing **Orchestrator Engine** and multiple replaceable specialist engines. The orchestrator owns the project graph, task decomposition, dependency scheduling, resource admission, retries, quality gates, provenance, and final assembly. Specialist engines never coordinate with each other directly and never own project state. They receive immutable task contracts and return immutable, versioned artifacts.

The system must degrade gracefully. A failed, slow, unavailable, rate-limited, or low-quality specialist must not stall unrelated work or corrupt completed artifacts. "No disruption" is an engineering objective, not an absolute guarantee; isolate faults, bound their blast radius, and preserve resumability.

## 2. Execution graph

Represent each production as a directed acyclic graph (DAG) G=(V,E). Each node v is a task such as script analysis, shot planning, image generation, video generation, speech synthesis, music, compositing, or validation. Edge (u,v) means v cannot start until u has produced an accepted artifact.

Every task contract contains:
- taskId, projectId, idempotencyKey, taskType, inputArtifactIds, outputSchemaVersion;
- hard constraints: privacy, locale, duration, dimensions, aspect ratio, rights/license, safety and budget ceiling;
- soft objectives: quality, latency, cost and continuity;
- resource estimate: CPU, RAM, GPU class, VRAM, storage, network and provider concurrency;
- deadline, retry budget, fallback policy and cancellation token.

Only the orchestrator mutates task state. Valid state transitions are QUEUED -> READY -> RESERVED -> RUNNING -> VALIDATING -> SUCCEEDED, with explicit RETRY_WAIT, DEGRADED, FAILED, CANCELLED and BLOCKED states. Terminal states are immutable except through a new task revision.

## 3. Feasibility before scoring

Never score or dispatch an engine before hard eligibility filtering. Engine i is eligible for task j only when:
E_ij = capability_ij AND privacy_ij AND license_ij AND locale_ij AND format_ij AND policy_ij AND budget_ij AND resource_ij.

If E_ij=false, engine i is excluded regardless of its quality score. Private-only tasks must never be routed to a remote provider. Do not silently relax hard constraints to improve speed.

## 4. Engine selection objective

For each eligible engine i, normalize measured metrics to [0,1]:
- q_ij: quality on the same task class, measured from evaluation sets and user-approved outcomes;
- l_ij: latency score, where lower p95 latency is better;
- c_ij: cost score, where lower unit cost is better;
- r_ij: reliability score based on rolling success rate and timeout rate;
- k_ij: continuity/consistency score for the task class;
- h_ij: hardware/resource efficiency score.

A configurable weighted score is:
S_ij = wq*q_ij + wl*l_ij + wc*c_ij + wr*r_ij + wk*k_ij + wh*h_ij,
where all weights are nonnegative and sum to 1. Initial weights are task-profile defaults, not universal constants. Example balanced profile: (wq,wl,wc,wr,wk,wh)=(0.35,0.15,0.10,0.20,0.15,0.05). For premium cinematic generation, increase wq and wk; for interactive previews, increase wl; for constrained devices, increase wh. Store the chosen weights and measured inputs in the decision trace.

Do not use a single global score across incomparable tasks. Calibrate per task family and engine version. Use confidence-adjusted quality q'_ij = max(0, q_ij - z*sigma_ij), where sigma is measured uncertainty and z is a configurable risk factor. Prefer an established engine over a new engine when expected scores are close but confidence is materially lower.

## 5. Resource admission and non-interference

Maintain separate bounded pools for local CPU, local GPU, memory, storage I/O, network, and each remote provider's concurrency/rate limit. Before dispatch, reserve the full estimated peak resource vector with a safety margin:
R_reserved = R_estimated * (1 + m),
where m is derived from observed estimation error (start with 0.20, then calibrate). Dispatch only if every pool remains below its configured hard cap after reservation.

A task is admissible only if:
for every resource dimension d: used_d + reserved_d <= capacity_d * utilization_limit_d.
Use conservative utilization limits; never allocate all memory/VRAM to jobs. Keep an interactive reserve for UI, preview and foreground audio. Background generation must yield or pause when thermal state, battery, memory pressure, or foreground demand crosses configured thresholds.

Do not run unbounded parallel requests. Start with per-provider concurrency=1 per project and a small global cap; raise only from measured throughput, error rate and provider quotas. Use weighted fair queuing across organizations/projects so one large render cannot starve other users. Within a project, prioritize foreground preview and interactive edits over background generation, then deadline-aware production work.

## 6. Queue priority and scheduling

Use a bounded priority score:
P_j = a*F_j + b*D_j + c*I_j + d*A_j,
where F is foreground urgency, D is deadline urgency, I is dependency criticality (tasks on the current critical path), and A is age/fairness credit. Normalize each term to [0,1]. Apply aging so low-priority tasks eventually progress. Enforce per-tenant quotas and weighted fair queuing; priority must not bypass resource admission or privacy constraints.

Estimate remaining project time using the DAG critical path, not the sum of all task durations:
T_project ≈ max over paths p of sum_{j in p} (T_p50_j + queue_wait_p95_j + validation_j) + assembly_margin.
Show ranges (p50/p90) rather than false precision. Recompute estimates when measured durations differ from predictions.

## 7. Fault isolation and retry policy

Each provider adapter has its own circuit breaker and bulkhead:
- CLOSED: requests flow within concurrency and rate limits.
- OPEN: stop new requests after a rolling failure/timeout threshold; use eligible fallback or wait.
- HALF_OPEN: allow a small probe sample; close only after healthy probes.

Use exponential backoff with full jitter:
delay_n = Uniform(0, min(cap, base * 2^n)).
Honor provider Retry-After and rate-limit headers. Retry only transient failures (timeouts, 429, selected 5xx, connection reset). Do not retry invalid input, policy rejection, license failure, or deterministic schema errors without changing the request.

Every remote submission uses a stable idempotency key. Persist task intent and provider job identifiers before/at submission; reconcile after process restart. A timeout after submission is an UNKNOWN outcome, not proof of failure: query by idempotency key/provider job ID before resubmitting. This prevents duplicate paid jobs.

Use bounded retries (initial default 2 retries after first attempt) and a total task deadline. On exhaustion, route to an eligible fallback engine or mark DEGRADED/FAILED with a clear reason. Never let a provider outage block local editing, preview, project open/save, or unrelated provider adapters.

## 8. Quality gates and adaptive repair

Every artifact passes schema, integrity, rights/license, duration, dimensions, decode and task-specific quality checks before downstream tasks consume it. For video: validate container/codec, frame rate, frame dimensions, duration, decode continuity, audio stream presence/synchronization and black/frozen-frame heuristics. For audio: validate sample rate, channel count, clipping/peak, silence, duration and decode.

Define quality gate Q_j >= threshold_j. If the artifact fails:
1. classify the failure (technical, semantic, continuity, audio, visual);
2. repair locally when deterministic and safe;
3. otherwise regenerate only the failed task or affected dependent subgraph;
4. preserve successful artifacts and cache keys;
5. require human approval for subjective or high-cost regeneration where configured.

Use perceptual metrics as signals, not sole truth. For character continuity, compare reference embeddings and explicit locked attributes; do not overwrite approved character bible data based on a single generated frame.

## 9. Cache and reproducibility

Cache key = SHA-256(canonical(taskType, normalizedPrompt, inputArtifactHashes, modelId, modelVersion, adapterVersion, parameters, locale, seed, outputSchemaVersion, rightsProfile)).
Never reuse cached results across incompatible privacy scopes, tenants, licenses, or model versions. Store artifact checksum, provenance, engine/version, parameters, timestamps and validation report. A cache hit is usable only after current policy and license checks.

## 10. Assembly and synchronization

Use a canonical project timebase (integer microseconds or rational frame ticks), not floating-point seconds, for timeline placement. Convert at boundaries to provider formats. Each clip has explicit in/out points, frame rate, audio sample rate, transition and synchronization metadata.

For audio/video synchronization, compute timestamps against the canonical timebase and resample only at controlled boundaries. Loudness normalization and ducking must preserve headroom; limiter is a safety stage, not a substitute for proper gain staging. Assembly is a separate DAG task that runs only after all required artifacts pass validation.

## 11. Observability and automatic tuning

Record per task and engine: queue wait, p50/p95 latency, cost, retries, timeouts, success rate, resource peak, quality score, cache hit rate and user correction rate. Use rolling windows and minimum sample counts. Do not adapt weights from tiny samples. Canary new engine versions on a small eligible share, compare against baseline, and automatically roll back when quality or reliability regresses beyond configured thresholds.

Expose a simple user-facing status: queued, generating, validating, assembling, ready, degraded or needs attention. Advanced traces and cost details belong in diagnostics, not the main editing surface.

## 12. Acceptance tests

1. A provider timeout does not block project editing, saving, preview or another provider.
2. A process restart resumes queued/running work without duplicate paid submissions.
3. Two organizations cannot share private artifacts or cache entries.
4. Resource caps are never exceeded under stress tests; foreground preview retains its reserve.
5. A low-confidence engine is not selected solely for a small latency advantage.
6. Only failed DAG nodes and affected descendants are regenerated.
7. Circuit breaker opens and recovers using controlled probes.
8. Fair scheduling prevents starvation across concurrent projects.
9. Final MP4 passes decode, duration, frame rate, audio sync and integrity checks.
10. Every routing decision is reproducible from its stored decision trace.

## 13. Implementation order

Phase A: task contracts, persistent DAG state, idempotency and provider adapter interface.
Phase B: bounded scheduler, resource reservations, per-provider bulkheads, circuit breakers and fair queue.
Phase C: engine registry, capability/rights/privacy filtering, measured scoring and decision traces.
Phase D: quality gates, artifact cache, selective repair and resumable assembly.
Phase E: load tests, fault injection, hardware benchmarks and measured weight calibration.

Do not claim universal maximum quality or zero interruption. The engineering target is predictable high quality and throughput under explicit resource limits, with graceful degradation and no cross-task/provider failure propagation.
