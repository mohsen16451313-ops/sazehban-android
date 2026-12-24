from __future__ import annotations

import shutil
import subprocess
import tempfile
from pathlib import Path

from app.media.storyboard import Storyboard


class RendererUnavailable(RuntimeError):
    pass


def render_motion_graphic(storyboard: Storyboard) -> bytes:
    """Render a self-hosted animated MP4 from a storyboard using local FFmpeg.

    No remote API, account, API key, or network request is used. This first
    renderer produces animated typographic/storyboard scenes, not photorealistic
    AI characters or generative footage.
    """
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        raise RendererUnavailable("FFmpeg is not installed on the media worker")

    font_candidates = (
        "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
        "/usr/share/fonts/truetype/noto/NotoSansArabic-Regular.ttf",
        "/usr/share/fonts/truetype/freefont/FreeSans.ttf",
    )
    font = next((path for path in font_candidates if Path(path).is_file()), None)
    if font is None:
        raise RendererUnavailable("No supported local font is installed")

    with tempfile.TemporaryDirectory(prefix="sazehban-media-") as directory:
        root = Path(directory)
        clips: list[Path] = []
        for shot in storyboard.shots:
            title_file = root / f"title-{shot.index}.txt"
            body_file = root / f"body-{shot.index}.txt"
            title_file.write_text(shot.title, encoding="utf-8")
            import textwrap
            body_file.write_text(textwrap.fill(shot.description, width=54), encoding="utf-8")
            clip = root / f"shot-{shot.index}.mp4"
            # Paths are generated locally; all process arguments are passed
            # without a shell. Text is read from files to avoid filter injection.
            vf = (
                f"drawbox=x='mod(t*100\\,1280)':y=0:w=240:h=720:color=0x315b78@0.24:t=fill,"
                f"drawtext=fontfile='{font}':textfile='{title_file}':"
                "fontcolor=white:fontsize=58:x=(w-text_w)/2:y=245:"
                "text_shaping=1:shadowcolor=black@0.5:shadowx=2:shadowy=2,"
                f"drawtext=fontfile='{font}':textfile='{body_file}':"
                "fontcolor=0xf1f5f9:fontsize=30:x=100:y=365:"
                "line_spacing=14:text_shaping=1"
            )
            command = [
                ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
                "-f", "lavfi", "-i",
                f"color=c=0x101c2b:s=1280x720:r=24:d={shot.duration_seconds}",
                "-vf", vf, "-an", "-c:v", "libx264", "-pix_fmt", "yuv420p",
                "-movflags", "+faststart", str(clip),
            ]
            completed = subprocess.run(command, capture_output=True, timeout=90, check=False)
            if completed.returncode != 0 or not clip.is_file():
                raise RuntimeError("Local FFmpeg failed to render a storyboard scene")
            clips.append(clip)

        concat_file = root / "concat.txt"
        concat_file.write_text(
            "".join("file " + chr(39) + clip.as_posix() + chr(39) + chr(10) for clip in clips), encoding="utf-8"
        )
        output = root / "sazehban-output.mp4"
        completed = subprocess.run(
            [ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
             "-f", "concat", "-safe", "0", "-i", str(concat_file),
             "-c", "copy", "-movflags", "+faststart", str(output)],
            capture_output=True, timeout=90, check=False,
        )
        if completed.returncode != 0 or not output.is_file():
            raise RuntimeError("Local FFmpeg failed to assemble the MP4")
        return output.read_bytes()
