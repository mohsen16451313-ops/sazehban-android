# Sazehban — UX/UI Design Baseline v1
Status: Design baseline committed for implementation; not a claim that every screen is implemented.
Target branch: feature/on-device-ai-independence-v2
Language baseline: Persian RTL; Arabic RTL and English LTR must be supported without layout mirroring bugs.

## Product principles
1. One coherent construction/project workspace, not a collection of disconnected mini-apps.
2. The assistant is a first-class entry point, but project records, finance, documents and operations remain directly accessible.
3. Keep the default experience calm and sparse. Advanced functions are contextual or under More/Settings.
4. Every visible control must perform a real action or be visibly disabled with a reason. Never show fabricated sample balances, progress or AI results as live data.
5. Preserve existing records and migration compatibility. UI redesign must not rewrite data models without a migration plan.
6. Sensitive actions require permission checks, confirmation and audit history.
7. Support offline states explicitly; queued writes must show pending/sync status.

## Visual design tokens
| Token | Value | Use |
|---|---|---|
| brand.primary | #145B62 | primary actions, active navigation |
| brand.deep | #173B3D | app bars, dark surfaces |
| brand.soft | #E5F0EE | selected/soft surfaces |
| accent.brass | #C49A48 | rare emphasis only |
| surface.canvas | #F4F7F4 | app background |
| surface.card | #FFFFFF | cards and sheets |
| text.primary | #1D3030 | primary text |
| text.secondary | #647575 | supporting text |
| status.success | #218653 | success |
| status.warning | #D58B24 | warning |
| status.error | #C44747 | error |
| border.subtle | #DCE5E2 | separators and outlines |

Typography: Persian-capable font (Vazirmatn where bundled/licensed; otherwise platform fallback); screen title 20–22sp, section title 16–18sp, body 14–16sp, metadata 12–13sp. Use tabular numerals for money and quantities. All tap targets >=48dp. Cards radius 12–16dp; restrained elevation; no decorative gradients on data-heavy screens. Light/dark themes must preserve semantic contrast.

## Global navigation
Bottom destinations (5): Home, Projects, Assistant, Tasks, More. Assistant is visually prominent but remains one navigation destination.
More contains Finance, Purchasing & Inventory, Sales & Units, People & Contractors, Engineering & Drawings, Documents, Reports, Research/Knowledge, Studio, Settings.
Keep active project context visible on project-scoped pages. Use a consistent top app bar with back navigation, concise title, and contextual actions. Do not duplicate navigation controls.

## Screen specifications

### A. Home / Dashboard
Purpose: answer “what needs my attention now?”.
Hierarchy:
- App bar: organization/project switcher, notifications, profile.
- Greeting and active-project selector.
- Four compact KPI slots: active projects, overall progress (only when calculated), pending tasks, approvals/overdue items.
- “Needs attention” list with severity, source, due date and one direct action.
- Recent activity feed.
- Quick actions limited to common tasks (new project, add expense, create task, upload document); hide actions unavailable to the role.
States: first-run empty state with create/join project; loading skeleton; offline cached view with timestamp; permission-limited view; error with retry.
No invented totals or fake progress.

### B. Projects
List: search, status filters (Active / Paused / Completed / Archived), sort, create action.
Project card: name, location, status, verified progress if available, last updated.
Create/edit flow sections:
1. Identity: name, code, type/use, owner/client, project manager.
2. Location: address and optional map coordinates.
3. Land/legal: deed/registry identifiers, land area, permits and expiry dates.
4. Building composition: buildings, above/below-ground floors, units by use, parking/storage.
5. Schedule: start, planned completion, actual completion.
6. Budget: currency-labelled approved budget and source.
Validation: required identity fields; nonnegative areas/counts; valid date ordering; duplicate project code warning.
Project detail tabs: Overview, Profile, Buildings & Units, Team, Schedule, Finance, Purchasing, Site Operations, Engineering, Documents, Reports, Activity/Audit.
Every tab must be project-scoped and display the active project name.

### C. Project workspace
Overview with progress milestones and outstanding decisions. Module shortcuts: Finance, Purchasing, Inventory, Contractors, Team, Schedule, Daily Reports, Drawings, Quantity Takeoff, Quality, Safety, Documents.
Do not display a shortcut if its module is unavailable to the current user; otherwise show an explicit unavailable state rather than a dead button.

### D. Tasks & Site Operations
Views: My Tasks, Today, Board/List, Schedule, Daily Reports, Inspections, Safety.
Task fields: title, project, responsible person, due date, priority, status, dependencies, attachments, completion evidence.
Daily report: date/weather (optional), work performed, labor, equipment, materials consumed, delays/blockers, safety/quality observations, photos and author.
Workflow: Draft -> Submitted -> Reviewed -> Approved/Returned. Preserve revisions and author identity.
Safety-critical notices must not be buried in generic notifications.

### E. Finance
Dashboard: balances by account/currency, income, expenses, receivables, payables, due commitments. Clearly distinguish cash balance from project budget and forecast.
Pages: Transactions, Add Income, Add Expense, Receipts, Payments, Transfers, Accounts, Parties, Contracts, Checks, Approvals, Ledger, Reports.
Transaction fields: project, type, amount, ISO currency, effective date, account, counterparty, category, description, attachment, creator.
Rules: use decimal-safe arithmetic; never mix IRR and toman without explicit labels; posted records are corrected by reversal/adjustment, not silent deletion; enforce role permission and audit.
Empty state must invite first real transaction and explain no records exist.

### F. Purchasing & Inventory
Purchase flow: Request -> Approval -> Quote comparison -> Purchase order -> Receipt -> Invoice match -> Payment -> Close.
Quote comparison includes unit price, quantity, freight, taxes, total landed cost, delivery date, payment terms, validity and vendor history. Show calculation basis.
Inventory: items, units, locations, receipts, issues, returns, counts, reorder threshold, stock ledger. Block negative stock unless explicit policy permits it and audit is written.

### G. Sales & Units
Unit register with building/floor/area/use, status (Available / Reserved / Sold / Assigned), linked customer, contract, price, installments, receipts and balance.
Prevent duplicate active sale assignment to the same unit. Link contract cashflows to finance records; do not duplicate sums.

### H. People & Contractors
People: directory, role, department, employment/contract details, attendance, leave, work logs and performance notes.
Contractors: qualification, scope, contract, dates, amount/currency, advance, milestones, statements, deductions, guarantees, insurance/safety documents and history.
Payroll and personal identifiers are permission-restricted. Performance feedback is constructive and auditable.

### I. Engineering & Drawings
Drawing register: discipline, drawing number, revision, issue date, status, author, attachments and superseded revision.
Viewer: zoom/pan, page navigation, metadata, comments/markups where supported.
Quantity takeoff: item, measurement unit, dimensions, count, formula, source drawing/revision and computed quantity.
Estimate: rate source/date, quantity, unit rate, coefficients, subtotal and revision history.
3D viewer must state supported formats and limitations; do not label metadata-only IFC parsing as full BIM geometry.
All computed quantities must show units and calculation trace.

### J. Documents
Folders, upload/import, scan, PDF/image preview, tags, project association, version history, expiry date, approval workflow, download/share permissions and audit.
Show upload progress, checksum/verification status and recoverable failure. Do not imply encrypted storage unless encryption is actually enabled and tested.

### K. AI Assistant
One conversation surface with text, voice, image/document attachments, history and stop/cancel for long operations.
Assistant states: Ready, Thinking, Needs input, Awaiting approval, Running tool, Completed, Failed, Offline/model unavailable.
Every tool-backed answer distinguishes retrieved facts, calculated results and suggestions. Cite source records where possible.
Before writing or approving a financial, legal, personnel or destructive operation, show a concise preview and require confirmation.
If a model is not installed or unavailable, state that honestly; do not substitute a fabricated answer for tool execution.

### L. Studio
Separate workspaces for Image, Image Edit, Video, Animation/GIF, Speech, Audio Mix and Exports.
Each job shows engine, model availability, queued/running/completed/failed state, output path, dimensions/duration, and errors.
Clearly distinguish generative video from slideshow/video editing; clearly distinguish generated animation from GIF encoding of supplied frames.

### M. Research & Reports
Research: query, source list, source date, credibility notes, saved research file, citations and report export.
Reports: project status, finance, purchasing, inventory, workforce, progress, contractor performance and document status. Every chart/table must be based on identified records and date range.

### N. Notifications
Grouped by urgent, due soon and informational. Each notification deep-links to the underlying record and offers mark-read/snooze where supported. Avoid noisy repeated alerts; retain audit-critical notifications.

### O. Settings & Organization
Profile, organization, members, roles/permissions, language, calendar, number/currency formats, theme, notifications, privacy/security, backup/restore, connected devices, sync status and About.
Dangerous actions require re-authentication/confirmation as appropriate. Backup status must show last successful backup and restore-test status separately.

## Shared components and behavior
- AppBar, ProjectContextChip, SearchField, FilterChips, KPI, RecordCard, StatusPill, EmptyState, ErrorState, OfflineBanner, LoadingSkeleton, FormSection, MoneyField, DateField, AttachmentPicker, ConfirmationSheet, AuditTimeline, Pagination/LoadMore.
- Use semantic Material 3 components with consistent spacing; no custom one-off controls unless necessary.
- Forms retain draft on rotation/process recreation where safe; show field-level validation and a summary for long forms.
- Prevent duplicate submission; provide progress and idempotency for network/worker actions.
- All destructive or financially consequential actions require explicit confirmation.
- Accessibility: content descriptions, screen-reader order, scalable font, adequate contrast, keyboard navigation where applicable.
- Localization: no hard-coded Persian strings in business logic; pluralization and date/currency formatting through localization layer. RTL/LTR must be tested.

## Delivery sequence
1. Inventory existing screens, navigation, data sources and permissions; map each existing feature to this specification.
2. Implement design tokens and shared components without changing persisted schemas.
3. Redesign Home and global navigation; add UI tests for navigation, empty/loading/error/offline states.
4. Redesign Projects and Project Workspace; verify Room-backed records and migration compatibility.
5. Implement each business module incrementally, connecting only existing verified data/services.
6. Implement AI/Studio screens against actual capability registry; unavailable engines remain clearly unavailable.
7. Run unit, Compose UI, Room migration, accessibility, RTL/LTR and regression tests after each batch.
8. Device acceptance on a physical Android device; check small/large screens, keyboard, rotation, offline and process recreation.

## Definition of done per screen
- Approved visual reference and component inventory.
- Correct route and back-stack behavior.
- Real data source and permission contract documented.
- All controls wired; no dead controls.
- Loading, empty, offline, error, success and denied states covered.
- Form validation and duplicate-submit prevention.
- Accessibility and RTL/LTR checks.
- Unit/UI/regression tests pass.
- No regression to existing records or migrations.

## Non-goals / honesty constraints
This document is a design and implementation baseline, not proof that these screens or capabilities already exist. Do not fabricate data, claim unsupported CAD/BIM or generative media, or release a build before physical-device acceptance and release-signing checks.


## Visual layout specification — mobile baseline (360 × 800 dp)

This section turns the design direction into measurable layout rules. Values are dp unless stated otherwise.

### Global frame
- Safe content area: respect status/navigation bars and IME; never draw form actions beneath system bars.
- Horizontal page inset: 16; vertical section gap: 16; card internal padding: 16.
- App bar: 56 high; title aligned to reading direction; one leading navigation action and at most two contextual actions.
- Bottom navigation: 72 high plus system inset; labels remain visible; selected destination uses brand.primary and brand.soft.
- Minimum interactive target: 48 × 48; icon visual size 20–24.
- Standard card radius: 16; input radius: 12; modal radius: 20.
- Primary button: 48 high, full width for primary form submission; secondary action uses outlined/text treatment.
- Forms: label above field, helper/error below; never rely on placeholder as the only label.
- Lists: 12 vertical gap between records; separators only inside dense data tables.
- Sticky form action area must resize with keyboard and preserve scroll-to-focused-field.

### Home screen wireframe
1. App bar (56): organization/project selector at start; notifications and profile at end.
2. Brand/project header (compact card, 120–148 high): product title, active project name and language selector. No religious quotation or marketing copy in the operational header.
3. KPI strip: two columns on 360dp width; each tile 88–104 high; only verified counts/totals.
4. Attention section: heading + count; list rows 72–88 high with severity, short reason, due date and one action.
5. Recent activity: compact chronological rows with actor, action, timestamp and record link.
6. Bottom navigation: Home, Projects, Assistant, Tasks, More. During migration, preserve existing destinations and deep links; do not silently repurpose Expenses or Contracts routes.

### Projects list wireframe
1. App bar: title + create.
2. Search field: 48 high, full width.
3. Horizontal status filter chips; selected chip uses filled soft brand surface.
4. Sort/filter control on a separate compact row when width is constrained.
5. Project rows/cards: name (single/two lines), location, status, last updated; progress shown only when backed by milestone data.
6. Empty state: short explanation + create project action; no sample projects.

### Project details wireframe
1. Header: project name, status and overflow.
2. Compact context summary: location and project manager.
3. Horizontal scrollable tab row with clear active underline; preserve selected tab on rotation.
4. Overview: milestone progress, key facts, pending approvals and latest activity.
5. Each tab loads its own records with scoped filters and empty/error states.
6. Any action that changes active project must update all child routes and prevent stale project context.

### Finance wireframe
1. App bar: Finance + active project selector.
2. Summary row: account balances by currency; never combine unlike currencies.
3. Date-range selector and transaction type filters.
4. Transactions list: amount, currency, counterparty, category, date and posted/pending state.
5. Floating/primary add action opens a typed transaction flow.
6. Transaction form: amount + currency, date, account, counterparty, category, description and attachment; show calculated totals only when calculation basis is explicit.
7. Confirmation sheet summarizes exact amount, account and effect before posting.

### Assistant wireframe
1. App bar: assistant identity, model/runtime availability and conversation menu.
2. Conversation history fills the available area; distinguish user, assistant and tool execution messages.
3. Tool progress appears as a compact inline activity item, not a fake natural-language completion.
4. Composer anchored above IME: attachment, multiline input and send; voice action only if ASR runtime is available.
5. Approval card for consequential actions: operation, target record, exact changes, confirm/cancel.
6. Failure state includes retry or safe alternative and preserves the user's draft.

### Shared interaction states
- Loading: stable skeleton matching final geometry; no jumping layout.
- Empty: explain why no records appear and provide one permitted next action.
- Error: concise cause when safe, retry action, preserve form values.
- Offline: banner with last successful sync time; distinguish cached read-only from queued write.
- Permission denied: explain missing permission; never expose hidden values.
- Success: confirmation tied to persisted record ID or returned result.
- Pending sync: persistent pending marker until server acknowledgement; do not claim synchronization early.

### Navigation and legacy-route migration
- Keep current Home, Projects, Expenses and Contracts routes reachable while the destination structure evolves.
- The assistant route remains directly accessible.
- New Tasks and More destinations must not replace existing routes until their screens and deep links are implemented and tested.
- Route aliases must preserve incoming intents and project_name extras.
- Back behavior: close modal/sheet first, then child route, then parent destination; avoid unexpected app exit.

### Acceptance screenshots and review package
For each screen capture at 360 × 800dp and one larger device width:
- default populated state using non-production fixture data clearly labelled as test;
- empty state;
- loading state;
- error/offline state;
- keyboard-open form state;
- RTL Persian and LTR English layouts.
Screenshots are review artifacts only; passing screenshot review does not replace functional tests.

## Implemented navigation migration — 2026-12-27
- Main bottom navigation now exposes Home, Projects, Assistant, Tasks and More in the approved order.
- Assistant continues to open the existing AiAssistantActivity with the active `project_name` extra.
- Tasks opens the existing OperationsActivity with the active `project_name` extra; this is an operations entry point, not a claim that a separate task-management product has been completed.
- More is a compact legacy/module hub. It keeps Expenses and Contracts reachable in the existing MainActivity state, and opens registered Finance, Contractor Directory, Purchases, Sales, Documents, Project Team, Estimator, Plan Measurement, Media Studio, AI Knowledge and Backend Connection activities with project context where applicable.
- No existing database schema or stored records are changed by this navigation-only migration.
- This implementation is an incremental navigation shell. It does not complete the redesign of every destination screen, and must pass CI plus device navigation/back-stack checks before acceptance.
