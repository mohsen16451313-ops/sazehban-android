# Remote AI consent gate

This change adds a persistent default-deny consent store and a policy gate for
future remote-AI execution paths.

## Required conditions

Remote execution is authorized only when all of the following hold:

- The user has persistently enabled remote-AI consent in the app.
- The user explicitly selects remote execution for this specific request.
- The request is classified as PUBLIC_PROMPT.
- No ready local engine can handle the request.
- The capability is text, image, video, or speech generation.
- Network, endpoint, and credentials are available.

The store uses app-private SharedPreferences and defaults to false. Revocation
is immediate after a successful setGranted(false) call. The caller must stop
and surface a local error if persisting a consent change returns false.

## Integration boundary

This branch does not contain a remote AI HTTP client or a configured remote
provider. The gate is an authorization primitive, not a claim that remote AI
is connected. Any future remote client must call RemoteAiExecutionGate.decide
immediately before serialization/network I/O and transmit nothing unless
mayTransmitPrompt is true. Do not reuse this gate for project, financial,
personal, or business-sync data.

The current Studio screens use local assistant navigation and on-device
Media3/TTS workflows. They do not call a remote AI provider. No endpoint,
credential, model, or server is fabricated by this change.
