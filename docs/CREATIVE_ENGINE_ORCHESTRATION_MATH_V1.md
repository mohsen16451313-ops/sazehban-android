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


---

# Architecture decision record — selected production design (2026-12-24)

## Decision

Adopt a **single logical Orchestrator with a durable workflow DAG and independently isolated specialist adapters/workers**. Do not create a network microservice for every tiny operation. A "small engine" is first a versioned capability/module with a narrow contract; it becomes a separate process or service only when independent scaling, security isolation, GPU placement, or failure containment justifies the operational cost.

This hybrid design is the best fit for Sazehban:
- Android remains the interactive edge client: project editing, local preview, lightweight audio/image operations, offline work and export where supported.
- A server-side control plane owns durable jobs, scheduling, provider adapters, quotas, event history and artifact metadata.
- GPU/CPU workers execute isolated tasks in bounded pools.
- Object storage holds immutable, content-addressed artifacts; the database stores metadata and workflow state, not large media blobs.
- Providers are replaceable adapters. The orchestrator speaks Sazehban contracts, never vendor-specific payloads.
- A modular monolith is acceptable for the first control-plane deployment; keep module boundaries and contracts so workers can be extracted later without redesign.

## Why this wins over "many microservices"

Too many tiny network services increase latency, deployment complexity, retries, distributed consistency problems and monitoring cost. The chosen design keeps task granularity small in the DAG but process/service granularity coarse enough to operate reliably. Split only measured bottlenecks (for example GPU video generation, speech synthesis, rendering) into worker pools. Keep deterministic CPU tasks in-process or shared worker pools where practical.

## Logical engine map

### A. Orchestrator / director (single authority)
1. Request interpreter and project brief normalizer.
2. Script/story analyst: beats, acts, scene intent, dialogue and factual/source constraints.
3. Story planner: scene graph, shot list, shot duration and coverage.
4. Continuity director: Story Bible, character/location/prop locks, approved references.
5. DAG planner: task nodes, dependencies, deadlines, budgets and recovery boundaries.
6. Engine registry and capability matcher.
7. Resource admission and fair scheduler.
8. Quality supervisor: acceptance gates, repair decisions and escalation.
9. Timeline compiler and final assembly coordinator.
10. User-facing progress and explainable decisions.

The director is a coordinator, not a single giant generative model. Each reasoning capability can use a separate model or deterministic module, but only the director can commit workflow state.

### B. Specialist task families

**Pre-production**
- Language/script normalization and multilingual consistency.
- Story structure and beat analysis.
- Historical/factual research with source ledger where documentary accuracy is requested.
- Character, costume, prop and location bible generation.
- Storyboard and shot breakdown.
- Camera, lens, lighting, composition and art-direction planning.
- Prompt compiler and reference pack builder.

**Visual production**
- Concept art and character turnaround.
- Environment and prop generation.
- Keyframe generation.
- Image-to-video / text-to-video shot generation.
- Character performance / lip-sync where supported.
- Motion interpolation or deterministic 2D rigging for appropriate styles.
- Background/foreground separation, matte and compositing.
- Upscale, denoise, stabilization and color pipeline.
- Subtitle/title/graphic generation.

**Audio production**
- Text normalization and Persian pronunciation dictionary.
- Voice casting/profile selection with consent and licensing checks.
- Speech synthesis per character and narrator.
- Dialogue timing/alignment and optional lip-sync timing.
- Foley and discrete sound effects.
- Ambience and environmental beds.
- Original/cleared music generation or licensed music selection.
- Dialogue cleanup, denoise, EQ, compression, loudness and ducking.
- Stem mastering and final mix.

**Post-production**
- Timeline compilation.
- Transitions and shot continuity.
- Color management and grading.
- Audio-video synchronization.
- Captions, subtitles and language variants.
- Render/export.
- Technical QC, perceptual QC and human review.

These are task families, not a requirement for dozens of deployed services. Registry entries define input/output schemas, resource profile, privacy class, license, supported languages, limits, quality evaluator and adapter version.

## Project execution graph: hierarchical DAG

Use a hierarchical DAG (workflow -> sequence -> scene -> shot -> media task), not a flat list of thousands of unrelated jobs.

Example:
1. Brief -> normalized project spec.
2. Script -> story beats -> scene outline.
3. Scene outline -> parallel scene research/reference gathering and character/location bible.
4. Scene package -> shot list + storyboard.
5. Approved storyboard -> per-shot parallel visual generation and per-dialogue audio generation.
6. Shot candidates -> continuity/QC gates.
7. Accepted shots + dialogue + SFX + music -> timeline compile.
8. Timeline -> compositing/color/audio mix -> final render.
9. Final render -> decode/QC -> preview approval -> deliverables.

Parallelize only independent branches. A scene's final assembly waits for all required shot/audio assets. A failed shot does not restart the entire episode; it invalidates only descendants that depend on that shot.

Support human approval checkpoints for script, storyboard, key character references, expensive regeneration and final master. Users may disable checkpoints for low-risk drafts, but never bypass privacy, rights, validation or safety gates.

## Artifact and data contracts

Every artifact is immutable and content-addressed:
- artifactId and SHA-256;
- media type, codec, dimensions, frame rate, duration and audio sample rate/channels as applicable;
- source task, project/scene/shot IDs and revision;
- model/provider/adapter versions and generation parameters;
- prompt/reference hashes and seed where available;
- license/consent provenance and privacy classification;
- QC results and approval state.

Use a manifest to assemble deliverables. Never rely on filenames or mutable remote URLs as identity. Uploads use multipart/resumable transfer and checksum verification. Temporary URLs are short-lived and scoped. Large media must not pass through the orchestrator process memory.

## Canonical timeline mathematics

Use a rational frame clock and integer sample clock. Let project frame rate be F=p/q frames per second. Frame n has time:
t_n = n*q/p seconds.
Audio sample m at sample rate S has time:
u_m = m/S seconds.
All edits are represented as integer frame/sample boundaries. Use a rational mapping between the two clocks; do not accumulate floating-point durations per clip.

Each shot has [inFrame,outFrame), transition overlap, layer order, transform keyframes, color parameters and audio routing. Validate that the total timeline duration is derived from the compiled edit decision list, including overlaps, rather than summing clip lengths naively.

Transitions are typed operations (cut, dissolve, wipe, match transition, audio crossfade, etc.) with explicit duration and handles. The compiler checks that both clips have sufficient handles; otherwise it shortens or rejects the transition instead of producing black gaps or invalid overlaps.

## Audio design

Mix as separate buses: dialogue, narration, Foley/SFX, ambience, music and accessibility/alternate-language tracks. Each clip has source in/out, timeline start, gain automation, pan, fades and optional ducking sidechain.

Ducking is driven by dialogue activity envelope with attack/release smoothing; avoid abrupt gain changes. Normalize to the delivery target selected for the destination platform, preserve true-peak headroom, and measure loudness/true peak after encoding. Do not hard-code one loudness target for every platform. Keep stems so a language change does not require regenerating the entire film.

For Persian, keep a pronunciation lexicon and allow phoneme/word timing corrections. TTS output is not considered lip-sync-ready until alignment data or an explicit manual timing pass exists.

## Visual continuity and cinematic quality

Continuity is not solved by one similarity score. Use a layered evidence set:
- immutable approved character/location/prop reference IDs;
- explicit locked attributes (face identity, costume, palette, age range of fictional character, props);
- image/reference embeddings as supporting signals;
- shot-to-shot color, lighting, screen direction and geography checks;
- temporal flicker, warping and frame stability checks;
- human review for ambiguous identity or acting failures.

A QC failure should name the failed constraint and affected time range. Regenerate a shot only after the prompt/reference/conditioning correction is recorded. Keep the prior accepted version available for rollback.

## Scheduling and optimization — final objective

First apply hard constraints. Then select a plan across eligible engines, not merely one engine per task. The workflow objective is multi-objective:

Minimize J = lambda1 * critical_path_latency
           + lambda2 * total_cost
           + lambda3 * expected_quality_loss
           + lambda4 * failure_risk
           + lambda5 * resource_pressure

subject to privacy, license, budget, resource, provider quota, deadline and dependency constraints.

Do not collapse all goals into a single score where a cheap but unacceptable result can beat a quality floor. Use lexicographic gates:
1. hard policy/privacy/license correctness;
2. minimum quality floor;
3. reliability floor;
4. optimize latency/cost/resource pressure within remaining feasible choices.

For premium cinematic profile, raise quality floor and allow longer render. For preview profile, use proxy resolution/short samples and prioritize latency. For final master, use highest validated settings and full QC.

Estimate task duration using per-engine/task-class quantiles (p50/p90), not a global average. Estimate project completion from the DAG critical path and queue wait. Parallelism is bounded by the minimum of provider quotas, GPU slots, RAM/VRAM admission, storage throughput and network limits. Add a small reserve for interactive editing and recovery.

## Reliability design: exactly-once effect, not magical exactly-once execution

Distributed systems cannot generally guarantee that an external provider performed a paid operation exactly once after a lost response. Use at-least-once delivery with idempotency keys and reconciliation to obtain an exactly-once *effect* where the provider supports it. If provider idempotency is absent, mark submission outcome UNKNOWN and reconcile before retry; never blindly resubmit.

Required patterns:
- transactional outbox for durable dispatch;
- inbox/deduplication for events;
- idempotent task handlers;
- leases with fencing tokens to prevent stale workers committing results;
- heartbeat and timeout detection;
- per-provider circuit breaker, bulkhead and rate limiter;
- exponential backoff with jitter and Retry-After support;
- dead-letter queue with operator-visible reason;
- checkpoints and resumable uploads;
- bounded retries and total deadline;
- cancellation propagation and cleanup of temporary artifacts.

## Adaptive quality and cost strategy

Offer three named render profiles:
- **پیش‌نمایش سریع:** low-cost/low-resolution proxies, short clips, fast audio draft, watermark optional; never label as final.
- **متعادل:** approved references, normal target quality, standard QC.
- **سینمایی:** highest eligible quality, stronger continuity checks, full-resolution render, high-quality audio mix, full QC and approval.

The user selects quality intent; the scheduler calculates the feasible plan and displays estimated time/cost/resource use before expensive remote execution. The system can suggest a cheaper equivalent, but must not silently downgrade.

Use multi-stage generation: cheap storyboard/animatic first; approve shot intent; generate expensive final shots only after references and framing are accepted. This reduces waste more effectively than indiscriminately launching many expensive models in parallel.

## Android and server split

**Android edge**
- project/storyboard/timeline editor and preview;
- local autosave and offline queue;
- local low-cost tasks and deterministic processing;
- Media3 Transformer for supported local transforms/export;
- device capability/thermal/battery monitoring;
- resumable sync and user-visible job status.

**Server control plane**
- durable DAG and event store;
- engine registry and routing;
- queue, quotas, policy, identity and billing/cost accounting;
- artifact manifest and object storage coordination;
- provider API adapters and worker dispatch;
- telemetry and recovery.

**Worker pools**
- GPU visual generation;
- speech/audio generation;
- deterministic media render/transcode;
- analysis/QC.

Media3 Transformer is the correct Android-native baseline for supported editing/export operations, including trimming, cropping, effects, image inputs and audio processors. It is not a substitute for generative video models. For server-side complex filter graphs and multi-stream assembly, use a dedicated media render worker with a declarative edit decision list; FFmpeg's filtergraph model supports connecting multiple inputs/outputs and audio/video processing. Keep the edit decision list vendor-neutral so the render backend can be replaced.

## Quality assurance and rollout gates

### Contract tests
- every adapter passes schema, capability, cancellation, timeout, idempotency and license tests;
- provider error mapping is deterministic and never leaks secrets;
- no adapter may mutate project state directly.

### Fault-injection tests
- kill worker mid-generation;
- lose response after provider submission;
- disconnect network during upload;
- return 429/5xx/timeouts;
- corrupt or truncate an artifact;
- exhaust memory/VRAM;
- trigger device thermal severe/critical;
- restart control plane during active workflow.

Expected result: unrelated work remains available; accepted artifacts remain intact; no duplicate external paid job is created without reconciliation; workflow resumes from durable checkpoint.

### Performance tests
Measure p50/p90/p95 queue wait, task duration, end-to-end critical path, cost per accepted minute, retry rate, QC rejection rate, cache hit rate, memory/VRAM peak, render speed and user correction rate. Establish baselines per device class, model version, task type and quality profile.

### Release gates
1. local offline editing/preview unaffected by provider outages;
2. deterministic workflow replay from persisted event history;
3. no cross-tenant artifact/cache leakage;
4. bounded resource use under load;
5. no silent quality downgrade;
6. end-to-end short film test with dialogue, music, SFX, transitions, subtitles and final MP4;
7. physical-device playback, thermal and audio-sync tests;
8. backend/GPU load and recovery test;
9. legal/license and consent review for every connected model/provider.

## Research basis

- Android Media3 Transformer supports editing/export, trimming, cropping, effects, image inputs and audio processing; it is the native local editing baseline, not a generative model.
- FFmpeg filtergraphs provide a declarative model for connecting multiple media inputs and outputs for audio/video filtering and assembly.
- Microsoft Azure Architecture Center's Bulkhead pattern explains isolating pools so a failing component does not cascade across the system; combine with circuit breakers, retry and throttling.
- OpenTelemetry provides vendor-neutral traces, metrics and logs; use trace context to follow a project task across orchestrator, adapters and workers.
- Durable DAG workflow and per-task recovery practices reduce the need to restart an entire pipeline when one task fails.

References:
- https://developer.android.com/media/media3/transformer
- https://developer.android.com/media/media3/transformer/transformations
- https://www.ffmpeg.org/ffmpeg-all.html
- https://learn.microsoft.com/azure/architecture/patterns/bulkhead
- https://opentelemetry.io/docs/what-is-opentelemetry/
- https://opentelemetry.io/docs/concepts/observability-primer/
