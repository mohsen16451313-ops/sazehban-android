from __future__ import annotations

import re
from dataclasses import dataclass


@dataclass(frozen=True)
class Shot:
    index: int
    title: str
    description: str
    duration_seconds: int


@dataclass(frozen=True)
class Storyboard:
    title: str
    shots: tuple[Shot, ...]
    total_seconds: int
    format: str = "16:9"


def _clean(value: str, limit: int) -> str:
    value = re.sub(r"[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f]", " ", value)
    return re.sub(r"\\s+", " ", value).strip()[:limit]


def create_storyboard(prompt: str, duration_seconds: int = 12) -> Storyboard:
    """Turn a natural-language brief into a bounded, reproducible shot plan.

    This is the deterministic planning layer; it does not pretend to be an LLM.
    """
    brief = _clean(prompt, 4000)
    if not brief:
        raise ValueError("prompt cannot be empty")
    if not 6 <= duration_seconds <= 30:
        raise ValueError("duration_seconds must be between 6 and 30")

    sentences = [part.strip(" .،؛!?؟") for part in re.split(r"(?<=[.!?؟؛])\\s+|\\n+", brief)]
    sentences = [part for part in sentences if part]
    if len(sentences) < 3:
        chunks = [brief[i:i + 180].strip() for i in range(0, len(brief), 180)]
        sentences = [part for part in chunks if part]
    if not sentences:
        sentences = [brief]

    selected = sentences[:min(5, max(3, len(sentences)))]
    titles = ("آغاز", "گسترش", "اوج", "جزئیات", "پایان")
    base, remainder = divmod(duration_seconds, len(selected))
    shots = tuple(
        Shot(i + 1, titles[i], _clean(sentence, 220), base + (1 if i < remainder else 0))
        for i, sentence in enumerate(selected)
    )
    return Storyboard(title=_clean(brief, 90), shots=shots,
                      total_seconds=sum(shot.duration_seconds for shot in shots))
