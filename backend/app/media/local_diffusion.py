from __future__ import annotations

import os
import shutil
import subprocess
import tempfile
from pathlib import Path
from collections.abc import Callable

from app.media.storyboard import Storyboard, create_local_narration, create_storyboard
from app.media.audio import LocalAudioUnavailable, generate_original_ambient_score, synthesize_persian_narration


class LocalModelUnavailable(RuntimeError):
    """Raised when the offline inference runtime is not installed."""




def _diffusers_component_weights_ready(model_path: Path, components: tuple[str, ...]) -> bool:
    """Check that required Diffusers components have non-trivial local safetensors."""
    if not (model_path / "model_index.json").is_file():
        return False
    for component in components:
        component_path = model_path / component
        if not component_path.is_dir():
            return False
        weights = [
            path for path in component_path.rglob("*.safetensors")
            if path.is_file() and path.stat().st_size >= 1024 * 1024
        ]
        if not weights:
            return False
    return True


def local_video_models_ready() -> bool:
    image_value = os.getenv("SAZEHBAN_IMAGE_MODEL_PATH", "").strip()
    video_value = os.getenv("SAZEHBAN_VIDEO_MODEL_PATH", "").strip()
    if not image_value or not video_value or not shutil.which("ffmpeg"):
        return False
    image_path, video_path = Path(image_value), Path(video_value)
    if not image_path.is_dir() or not video_path.is_dir():
        return False
    # A directory alone is not a model: Diffusers requires a model index and
    # a CUDA runtime for the current SDXL + Stable Video Diffusion pipeline.
    if not _diffusers_component_weights_ready(image_path, ("unet", "vae", "text_encoder", "text_encoder_2")):
        return False
    if not _diffusers_component_weights_ready(video_path, ("unet", "vae", "image_encoder")):
        return False
    try:
        import importlib.util
        if importlib.util.find_spec("diffusers") is None:
            return False
        import torch
        return bool(torch.cuda.is_available())
    except (ImportError, OSError, RuntimeError, ValueError):
        return False


def _run(command: list[str], timeout: int = 300) -> None:
    result = subprocess.run(command, capture_output=True, timeout=timeout, check=False)
    if result.returncode:
        # Keep model paths and prompt text out of client-visible errors.
        raise RuntimeError("Local media processing command failed")


def generate_local_video(prompt: str, duration_seconds: int = 12, output_path: str | Path | None = None, progress_callback: Callable[[int], None] | None = None, narration_text: str | None = None, narration_requested: bool = False) -> bytes | Path:
    """Offline multi-shot text-to-video pipeline using locally stored model weights.

    Each storyboard shot is rendered as a keyframe with SDXL, animated with
    Stable Video Diffusion, then assembled into one H.264 MP4. No network calls
    or model downloads occur at inference time.
    """
    image_value = os.getenv("SAZEHBAN_IMAGE_MODEL_PATH", "").strip()
    video_value = os.getenv("SAZEHBAN_VIDEO_MODEL_PATH", "").strip()
    if not image_value or not video_value:
        raise LocalModelUnavailable("Local image/video model paths are not configured")
    image_path, video_path = Path(image_value), Path(video_value)
    ffmpeg = shutil.which("ffmpeg")
    if not image_path.is_dir() or not video_path.is_dir() or not ffmpeg:
        raise LocalModelUnavailable("Local image/video model weights or FFmpeg are missing")
    try:
        import torch
        from diffusers import StableDiffusionXLPipeline, StableVideoDiffusionPipeline
    except ImportError as exc:
        raise LocalModelUnavailable("Install the optional local-media dependencies") from exc
    if not torch.cuda.is_available():
        raise LocalModelUnavailable("A CUDA-capable NVIDIA GPU is required for local video inference")

    storyboard: Storyboard = create_storyboard(prompt, duration_seconds)
    # Models are loaded once per job, not once per shot.
    dtype = torch.float16
    with tempfile.TemporaryDirectory(prefix="sazehban-offline-video-") as directory:
        root = Path(directory)
        frames_root = root / "frames"
        frames_root.mkdir()
        image_pipe = None
        video_pipe = None
        try:
            image_pipe = StableDiffusionXLPipeline.from_pretrained(
                str(image_path), torch_dtype=dtype, local_files_only=True,
                use_safetensors=True,
            )
            image_pipe.enable_model_cpu_offload()
            video_pipe = StableVideoDiffusionPipeline.from_pretrained(
                str(video_path), torch_dtype=dtype, local_files_only=True,
                variant="fp16",
            )
            video_pipe.enable_model_cpu_offload()

            for shot in storyboard.shots:
                shot_prompt = (
                    f"{prompt[:900]}. Cinematic shot {shot.index}: "
                    f"{shot.description}. Consistent visual identity, coherent "
                    "cinematography, realistic lighting, detailed environment."
                )
                keyframe = image_pipe(
                    prompt=shot_prompt,
                    negative_prompt="text, subtitles, watermark, blurry, deformed, low quality",
                    width=1024, height=576, num_inference_steps=25,
                    generator=torch.Generator(device="cuda").manual_seed(20261225 + shot.index),
                ).images[0]
                frames = video_pipe(
                    keyframe, num_frames=25, decode_chunk_size=2,
                    generator=torch.Generator(device="cuda").manual_seed(20261225 + shot.index),
                    motion_bucket_id=127, noise_aug_strength=0.08,
                ).frames[0]
                shot_dir = frames_root / f"shot-{shot.index:02d}"
                shot_dir.mkdir()
                for frame_index, frame in enumerate(frames):
                    frame.save(shot_dir / f"frame-{frame_index:04d}.png")
                del keyframe, frames
                torch.cuda.empty_cache()
                if progress_callback is not None:
                    progress_callback(10 + int(80 * shot.index / len(storyboard.shots)))
        except LocalModelUnavailable:
            raise
        except Exception as exc:
            raise RuntimeError("Local diffusion inference failed") from exc
        finally:
            if video_pipe is not None:
                del video_pipe
            if image_pipe is not None:
                del image_pipe
            if torch.cuda.is_available():
                torch.cuda.empty_cache()

        clips: list[Path] = []
        for shot in storyboard.shots:
            shot_dir = frames_root / f"shot-{shot.index:02d}"
            clip = root / f"shot-{shot.index:02d}.mp4"
            _run([
                ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
                "-stream_loop", "-1", "-framerate", "7", "-i", str(shot_dir / "frame-%04d.png"),
                "-vf", "minterpolate=fps=24,scale=1280:720:flags=lanczos,format=yuv420p",
                "-t", str(shot.duration_seconds), "-an",
                "-c:v", "libx264", "-preset", "medium", "-crf", "19",
                "-movflags", "+faststart", str(clip),
            ], timeout=180)
            clips.append(clip)

        manifest = root / "concat.txt"
        manifest.write_text(
            "".join("file '" + clip.as_posix() + "'\n" for clip in clips),
            encoding="utf-8",
        )
        output = root / "sazehban-generated.mp4"
        _run([
            ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
            "-f", "concat", "-safe", "0", "-i", str(manifest),
            "-c", "copy", "-movflags", "+faststart", str(output),
        ], timeout=180)
        if not output.is_file() or output.stat().st_size < 1024:
            raise RuntimeError("Local MP4 output is missing or invalid")

        # Generate the ambient score locally. Narration is opt-in and requires
        # a locally installed Persian Piper model.
        music_path = root / "ambient-score.wav"
        generate_original_ambient_score(music_path, duration_seconds)
        voice_path = None
        if narration_requested and not (narration_text and narration_text.strip()):
            try:
                narration_text = create_local_narration(prompt, duration_seconds)
            except Exception as exc:
                raise LocalAudioUnavailable("Local narration model could not draft the requested voice-over") from exc
        if narration_text and narration_text.strip():
            voice_path = root / "narration.wav"
            synthesize_persian_narration(narration_text.strip(), voice_path)

        muxed = root / "sazehban-final.mp4"
        command = [ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-i", str(output)]
        if voice_path is not None:
            command.extend(["-i", str(voice_path), "-i", str(music_path),
                "-filter_complex",
                "[1:a]volume=1.0[voice];[2:a]volume=0.18[music];[voice][music]amix=inputs=2:duration=longest:dropout_transition=2[audio]",
                "-map", "0:v:0", "-map", "[audio]"])
        else:
            command.extend(["-i", str(music_path), "-map", "0:v:0", "-map", "1:a:0"])
        command.extend(["-c:v", "copy", "-c:a", "aac", "-b:a", "160k",
                        "-t", str(duration_seconds), "-movflags", "+faststart", str(muxed)])
        _run(command, timeout=180)
        if not muxed.is_file() or muxed.stat().st_size < 1024:
            raise RuntimeError("Local MP4 audio muxing failed")

        if output_path is not None:
            destination = Path(output_path).resolve()
            destination.parent.mkdir(parents=True, exist_ok=True)
            partial = destination.with_name(destination.name + ".partial")
            shutil.copyfile(muxed, partial)
            os.replace(partial, destination)
            return destination
        return muxed.read_bytes()


def local_image_models_ready() -> bool:
    image_value = os.getenv("SAZEHBAN_IMAGE_MODEL_PATH", "").strip()
    if not image_value:
        return False
    image_path = Path(image_value)
    if not image_path.is_dir() or not _diffusers_component_weights_ready(
        image_path, ("unet", "vae", "text_encoder", "text_encoder_2")
    ):
        return False
    try:
        import importlib.util
        if importlib.util.find_spec("diffusers") is None:
            return False
        import torch
        return bool(torch.cuda.is_available())
    except (ImportError, OSError, RuntimeError, ValueError):
        return False


def generate_local_image(prompt: str, output_path: str | Path,
                         width: int = 1024, height: int = 1024,
                         negative_prompt: str | None = None,
                         seed: int | None = None) -> Path:
    """Generate a PNG with local SDXL weights; inference never downloads models."""
    image_value = os.getenv("SAZEHBAN_IMAGE_MODEL_PATH", "").strip()
    if not image_value:
        raise LocalModelUnavailable("Local image model path is not configured")
    image_path = Path(image_value)
    if not image_path.is_dir() or not (image_path / "model_index.json").is_file():
        raise LocalModelUnavailable("Local SDXL model weights are missing")
    try:
        import torch
        from diffusers import StableDiffusionXLPipeline
    except ImportError as exc:
        raise LocalModelUnavailable("Install optional local-media dependencies") from exc
    if not torch.cuda.is_available():
        raise LocalModelUnavailable("A CUDA-capable NVIDIA GPU is required")
    if not prompt or not prompt.strip():
        raise ValueError("IMAGE_PROMPT_EMPTY")
    width = max(512, min(1536, (int(width) // 64) * 64))
    height = max(512, min(1536, (int(height) // 64) * 64))
    destination = Path(output_path).resolve()
    destination.parent.mkdir(parents=True, exist_ok=True)
    partial = destination.with_name(destination.name + ".partial")
    pipe = None
    try:
        pipe = StableDiffusionXLPipeline.from_pretrained(
            str(image_path), torch_dtype=torch.float16, local_files_only=True,
            use_safetensors=True,
        )
        pipe.enable_model_cpu_offload()
        generator = torch.Generator(device="cuda")
        generator.manual_seed(int(seed) if seed is not None else int.from_bytes(os.urandom(4), "big"))
        result = pipe(
            prompt=prompt.strip()[:4000],
            negative_prompt=(negative_prompt or "text, watermark, blurry, low quality, malformed").strip()[:1000],
            width=width, height=height, num_inference_steps=30,
            guidance_scale=7.0, generator=generator,
        )
        result.images[0].save(partial, format="PNG", optimize=True)
        if not partial.is_file() or partial.stat().st_size < 1024:
            raise RuntimeError("IMAGE_OUTPUT_INVALID")
        os.replace(partial, destination)
        return destination
    except LocalModelUnavailable:
        raise
    except Exception as exc:
        raise RuntimeError("Local SDXL image inference failed") from exc
    finally:
        partial.unlink(missing_ok=True)
        if pipe is not None:
            del pipe
        if torch.cuda.is_available():
            torch.cuda.empty_cache()
