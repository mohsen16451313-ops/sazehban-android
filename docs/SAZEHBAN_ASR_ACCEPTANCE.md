# Sazehban Persian ASR — implementation and acceptance record

## Implementation
- Runtime: `SazehbanPersianAsrRuntime`
- Engine: Sherpa-ONNX 2.0.4, offline NeMo CTC recognizer.
- Model: `Reza2kn/Shenava-Koochik-v1.0-sherpa-onnx` (Apache-2.0).
- Model files: `model.onnx` and `tokens.txt`.
- Model provisioning: automatic on first use; HTTPS HEAD metadata is checked; the server must provide a 64-character SHA-256 ETag and a bounded content length. Downloads are staged, resumable only when ETag and length metadata match, SHA-256 checked, then atomically installed in app-private storage.
- Inference: CPU provider, 2 threads by default; 16 kHz mono float PCM; normalization behavior is left to the model metadata (do not enable per-feature normalization).
- Microphone: RECORD_AUDIO permission; 16 kHz mono PCM capture for a bounded 12-second utterance; result is inserted into the composer and is not auto-sent.
- Audio attachment: PCM16 WAV only at this stage; mono/stereo and 8–48 kHz are accepted and converted to 16 kHz mono. Other containers/codecs must be rejected with an explicit message until MediaCodec decoding is implemented.

## Security and reliability constraints
- No audio is uploaded to a remote inference endpoint.
- Model files stay in app-private storage.
- Reject missing or non-SHA256 ETags, unknown sizes, oversized files, truncated transfers, and checksum mismatches.
- Keep partial files only when the transfer metadata is still identical.
- Never claim ASR readiness merely because the model files exist; require a non-empty real inference result.
- Microphone permission denial, unavailable hardware, empty recognition, and model download errors must be shown as actionable Persian status text.

## Required tests — all currently NOT RUN on a physical device
- [ ] Gradle compile against the pinned Sherpa-ONNX 2.0.4 artifact.
- [ ] Instrumented test creates OfflineRecognizer from the exact downloaded NeMo CTC model.
- [ ] Persian WAV fixture transcribes to the expected text within a documented tolerance.
- [ ] Silence fixture returns empty text without crashing.
- [ ] Mono and stereo WAV conversion; 8 kHz, 16 kHz, 44.1 kHz, and 48 kHz sample-rate handling.
- [ ] Invalid RIFF headers, truncated chunks, unsupported PCM formats, and over-duration files are rejected.
- [ ] Resume after interruption with matching ETag; restart from zero after ETag change.
- [ ] Corrupt model/token payload is rejected by SHA-256 verification.
- [ ] First-run provisioning works on a clean install and cached model is not downloaded again.
- [ ] Microphone permission grant/deny paths and real Persian capture are verified on the owner device.
- [ ] Airplane-mode inference works after model provisioning.
- [ ] Memory, latency, thermal behavior, and battery usage are measured on the POCO X5 (8 GB).

## Current acceptance status
- Code written: YES.
- Compile verified: NO.
- Model server headers and download verified live: NO.
- Persian inference verified: NO.
- Physical-device microphone verified: NO.
- Full audio-container decoding (MP3/M4A/AAC/OGG): NO.
- Release gate: CLOSED.

A code path or successful APK build is not sufficient to mark this capability PASS. Only the real tests above can change the status.
