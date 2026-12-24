from __future__ import annotations

import os
import shutil
import subprocess
import tempfile
from pathlib import Path


class LocalModelUnavailable(RuntimeError):
    pass


def local_video_models_ready() -> bool:
    image_value = os.getenv("SAZEHBAN_IMAGE_MODEL_PATH", "").strip()
    video_value = os.getenv("SAZEHBAN_VIDEO_MODEL_PATH", "").strip()
    if not image_value or not video_value:
        return False
    image_path = Path(image_value)
    video_path = Path(video_value)
    return bool(image_path.is_dir() and video_path.is_dir() and shutil.which("ffmpeg"))


def generate_local_video(prompt: str, duration_seconds: int = 6) -> bytes:
    """Generate a short image-conditioned AI video using locally stored weights.

    Model loading is offline-only. No API keys, remote inference, or model
    downloads are performed by this function.
    """
    image_value = os.getenv("SAZEHBAN_IMAGE_MODEL_PATH", "").strip()
    video_value = os.getenv("SAZEHBAN_VIDEO_MODEL_PATH", "").strip()
    if not image_value or not video_value:
        raise LocalModelUnavailable("Local image/video model paths are not configured")
    image_path = Path(image_value)
    video_path = Path(video_value)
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

    dtype = torch.float16
    with tempfile.TemporaryDirectory(prefix="sazehban-ai-video-") as directory:
        root = Path(directory)
        try:
            image_pipe = StableDiffusionXLPipeline.from_pretrained(
                str(image_path), torch_dtype=dtype, local_files_only=True,
                use_safetensors=True,
            )
            image_pipe.enable_model_cpu_offload()
            image = image_pipe(
                prompt=prompt[:1500], negative_prompt="blurry, distorted, low quality",
                width=1024, height=576, num_inference_steps=25,
                generator=torch.Generator(device="cuda").manual_seed(20261225),
            ).images[0]
            del image_pipe
            torch.cuda.empty_cache()

            video_pipe = StableVideoDiffusionPipeline.from_pretrained(
                str(video_path), torch_dtype=dtype, local_files_only=True,
                variant="fp16",
            )
            video_pipe.enable_model_cpu_offload()
            frames = video_pipe(
                image, num_frames=14, decode_chunk_size=2,
                generator=torch.Generator(device="cuda").manual_seed(20261225),
                motion_bucket_id=127, noise_aug_strength=0.08,
            ).frames[0]
            frames_dir = root / "frames"
            frames_dir.mkdir()
            for index, frame in enumerate(frames):
                frame.save(frames_dir / f"frame-{index:04d}.png")
            del video_pipe
            torch.cuda.empty_cache()
        except LocalModelUnavailable:
            raise
        except Exception as exc:
            raise RuntimeError("Local diffusion inference failed") from exc

        output = root / "sazehban-generated.mp4"
        result = subprocess.run(
            [ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
             "-framerate", "7", "-i", str(frames_dir / "frame-%04d.png"),
             "-vf", f"minterpolate=fps=24,tpad=stop_mode=clone:stop_duration={max(2, min(duration_seconds, 6))}",
             "-t", str(max(2, min(duration_seconds, 6))),
             "-c:v", "libx264", "-pix_fmt", "yuv420p",
             "-movflags", "+faststart", str(output)],
            capture_output=True, timeout=120, check=False,
        )
        if result.returncode != 0 or not output.is_file():
            raise RuntimeError("FFmpeg could not encode the locally generated frames")
        return output.read_bytes()
