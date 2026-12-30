# Sazehban Regression Gates

This checklist is mandatory for every change to the integrated assistant, composer, model runtime, or media studio.

## Protected baseline

- Preserve the integrated assistant/studio experience; do not replace it with an older screen or duplicate navigation.
- Before editing, record the current PR head SHA and compare the target file with the last verified implementation.
- Never rewrite a whole screen to fix one behavior. Make the smallest isolated change.
- Keep `main` untouched until the owner explicitly approves a verified release.
- Keep a rollback checkpoint before risky changes.

## Composer and conversation gates

- The `+` menu opens and offers image selection and general file selection.
- The selected attachment is visible, can be removed, and survives ordinary recomposition.
- The selected image/file bytes or readable content are actually passed to the appropriate model/tool. A filename-only placeholder is a failure.
- Sending by button and keyboard both work; no empty submission unless a supported attachment-only flow exists.
- New user messages and completed assistant responses remain visible; the latest message is brought into view after layout measurement.
- The message list remains scrollable while the composer stays available and does not cover the last message when the keyboard opens.
- Conversation history, new-chat action, and pending clarification behavior remain intact.
- No canned phrase-matcher response may be presented as generative AI. If no model is installed, report that honestly.

## Model and media gates

- Model catalog entries identify exact model source, format, size, checksum, and device requirements.
- Model installation is a real download/import with integrity verification, storage checks, progress, cancellation/retry, and persistent installed state.
- A model is not marked ready until it initializes and completes a real inference test.
- Speech input must have a clear supported path and honest failure handling; do not imply Google speech works when unavailable.
- Image generation is not ready until a real image is generated, displayed in the same conversation, and saved successfully.
- GPU/Vulkan presence or a successful build is not proof of runtime acceleration or successful generation.

## Verification before APK delivery

- Run unit tests, lint/compile, instrumentation tests that are available, and the Android APK workflow.
- Inspect the actual APK artifact, package ID, version, ABI, signing state, and native libraries.
- Check the PR diff for accidental deletion, screen replacement, duplicate modules, or regressions.
- Verify all gates above against the exact tested commit SHA.
- If device-only behavior cannot be tested without the owner's phone, label it UNVERIFIED and do not claim completion.
- Never call a debug APK a release, and never deliver an older artifact as the latest build.

## Required change report

Record: baseline SHA, changed files, exact commit SHA, tests run and outcomes, artifact SHA-256, and every unverified device-only item. Keep the user-facing report concise and factual.
