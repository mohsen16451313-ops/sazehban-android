# Creative Studio — Camera Motion v1

## Delivered behavior

The local Media3 export path can now apply a timestamp-dependent camera transform to every still-image scene. The image is sampled at different transforms over the scene duration; it is not merely held as an unchanged frame.

Available presets:
- `ken_burns`: slow zoom plus a restrained diagonal drift (default).
- `zoom_in`: gradual camera push-in.
- `zoom_out`: gradual camera pull-back.
- `pan_left_to_right`
- `pan_right_to_left`
- `pan_bottom_to_top`
- `pan_top_to_bottom`

The transformation uses Media3 `MatrixTransformation` and the frame presentation timestamp. It applies smoothstep easing and maintains a small zoom margin during pans to reduce exposed black borders.

## Request compatibility and safety

- Persisted request schema is version 2 and stores the selected preset.
- Older persisted requests that do not contain `motionPreset` remain readable and default to `ken_burns`.
- Unknown preset IDs are rejected; the renderer does not silently substitute an arbitrary effect.
- Existing image-count, per-scene duration, total-duration and output-file validation remain in force.
- The MP4 is still written to a pending file first. It is published only after technical QC and SHA-256 calculation.

## Verification

The Android instrumentation export test uses a patterned test image, runs the actual WorkManager → Media3 → Room path, extracts frames at two timestamps from the produced MP4, and asserts that the rendered frames differ. It also checks the persisted Room checkpoint, output file, duration, byte count and checksum.

This is an output-level motion regression test, not only a unit test of interpolation math.

## Honest capability boundary

This feature creates camera motion over still images and exports an actual MP4 locally. It does **not** create new character poses, facial animation, lip-sync, simulated walking, or generative text-to-video. Those require a separate animation/video-generation engine and a provider with valid integration credentials.

## First-use workflow

1. Select the prepared scene images in story order.
2. Choose a camera-motion preset for the scenes.
3. Set the display duration for each scene.
4. Add Persian narration (the on-device speech model must be installed) or select an existing audio file.
5. Export the MP4.
6. Verify playback and inspect the saved export history; the app validates the MP4 container, H.264 video track, duration and SHA-256 before marking it complete.
