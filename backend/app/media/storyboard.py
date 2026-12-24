from __future__ import annotations

import json
import os
import re
from functools import lru_cache
from pathlib import Path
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
    value = re.sub(r"[\x00-\x08\x0b\x0c\x0e-\x1f]", " ", value)
    return re.sub(r"\s+", " ", value).strip()[:limit]





def local_storyboard_model_ready() -> bool:
    value = os.getenv("SAZEHBAN_STORY_MODEL_PATH", "").strip()
    if not value:
        return False
    path = Path(value)
    if not path.is_dir() or not (path / "config.json").is_file():
        return False
    has_weights = any(path.glob("*.safetensors")) or any(path.glob("pytorch_model*.bin"))
    has_tokenizer = any((path / name).is_file() for name in
                        ("tokenizer.json", "tokenizer.model", "vocab.json"))
    return has_weights and has_tokenizer


@lru_cache(maxsize=1)
def _load_local_story_model(model_path: str):
    from transformers import AutoModelForCausalLM, AutoTokenizer
    import torch

    tokenizer = AutoTokenizer.from_pretrained(model_path, local_files_only=True)
    model = AutoModelForCausalLM.from_pretrained(
        model_path, local_files_only=True, trust_remote_code=False,
        torch_dtype="auto", low_cpu_mem_usage=True, device_map="cpu",
    )
    model.eval()
    return tokenizer, model, torch


def create_local_narration(brief: str, duration_seconds: int) -> str:
    model_path = os.getenv("SAZEHBAN_STORY_MODEL_PATH", "").strip()
    if not model_path or not local_storyboard_model_ready():
        raise RuntimeError("A local instruction model is required to draft narration")
    tokenizer, model, torch = _load_local_story_model(str(Path(model_path).resolve()))
    prompt = (
        "Write a natural, accurate Persian voice-over script for this short video. "
        "Use only facts supplied in the brief; do not invent dates, quotations or claims. "
        "Return only spoken Persian text, no headings, scene labels or JSON. "
        f"Target length about {max(25, duration_seconds * 3)} words. Brief: {brief[:3000]}"
    )
    messages = [
        {"role": "system", "content": "You write concise Persian documentary narration."},
        {"role": "user", "content": prompt},
    ]
    if hasattr(tokenizer, "apply_chat_template"):
        inputs = tokenizer.apply_chat_template(
            messages, add_generation_prompt=True, return_tensors="pt"
        )
    else:
        inputs = tokenizer(prompt, return_tensors="pt").input_ids
    with torch.inference_mode():
        generated = model.generate(
            inputs, max_new_tokens=260, do_sample=False,
            pad_token_id=tokenizer.eos_token_id,
        )
    result = tokenizer.decode(generated[0][inputs.shape[-1]:], skip_special_tokens=True)
    result = _clean(result, 5000)
    if len(result) < 12:
        raise RuntimeError("The local language model did not produce narration")
    return result


def _local_llm_shots(brief: str, duration_seconds: int) -> tuple[Shot, ...] | None:
    model_path = os.getenv("SAZEHBAN_STORY_MODEL_PATH", "").strip()
    if not model_path or not local_storyboard_model_ready():
        return None
    try:
        tokenizer, model, torch = _load_local_story_model(str(Path(model_path).resolve()))
        prompt = (
            "Create a cinematic storyboard for this video brief. Return only valid JSON "
            "with a 'shots' array of 3 to 5 objects. Each object must have 'title' and "
            "'description'. Keep characters, wardrobe, locations and visual style consistent. "
            "Do not add facts not present in the brief. Persian descriptions are preferred.\n"
            f"Duration: {duration_seconds} seconds. Brief: {brief}"
        )
        messages = [
            {"role": "system", "content": "You are a precise film storyboard planner. Output JSON only."},
            {"role": "user", "content": prompt},
        ]
        if hasattr(tokenizer, "apply_chat_template"):
            inputs = tokenizer.apply_chat_template(
                messages, add_generation_prompt=True, return_tensors="pt"
            )
        else:
            inputs = tokenizer(prompt, return_tensors="pt").input_ids
        with torch.inference_mode():
            generated = model.generate(
                inputs, max_new_tokens=700, do_sample=False,
                pad_token_id=tokenizer.eos_token_id,
            )
        text = tokenizer.decode(generated[0][inputs.shape[-1]:], skip_special_tokens=True)
        match = re.search(r"\{.*\}", text, flags=re.DOTALL)
        if not match:
            return None
        parsed = json.loads(match.group(0))
        values = parsed.get("shots")
        if not isinstance(values, list) or not 3 <= len(values) <= 5:
            return None
        titles = ("آغاز", "گسترش", "اوج", "جزئیات", "پایان")
        base, remainder = divmod(duration_seconds, len(values))
        shots = []
        for index, item in enumerate(values):
            if not isinstance(item, dict):
                return None
            title = _clean(str(item.get("title", titles[index])), 80)
            description = _clean(str(item.get("description", "")), 500)
            if not description:
                return None
            shots.append(Shot(index + 1, title or titles[index], description,
                              base + (1 if index < remainder else 0)))
        return tuple(shots)
    except Exception:
        # A local model is an enhancement, not a reason to block safe deterministic rendering.
        return None


def create_storyboard(prompt: str, duration_seconds: int = 12) -> Storyboard:
    """Turn a natural-language brief into a bounded, reproducible shot plan.

    This is the deterministic planning layer; it does not pretend to be an LLM.
    """
    brief = _clean(prompt, 4000)
    if not brief:
        raise ValueError("prompt cannot be empty")
    if not 6 <= duration_seconds <= 30:
        raise ValueError("duration_seconds must be between 6 and 30")

    sentences = [part.strip(" .،؛!?؟") for part in re.split(r"(?<=[.!?؟؛])\s+|\n+", brief)]
    sentences = [part for part in sentences if part]
    if len(sentences) < 3:
        chunks = [brief[i:i + 180].strip() for i in range(0, len(brief), 180)]
        sentences = [part for part in chunks if part]
    if not sentences:
        sentences = [brief]
    if len(sentences) == 1:
        sentences = [
            f"نمای آغازین و معرفی: {brief}",
            f"نمای اصلی و جزئیات موضوع: {brief}",
            f"نمای پایانی و جمع‌بندی: {brief}",
        ]
    elif len(sentences) == 2:
        sentences.append(f"نمای پایانی و جمع‌بندی: {sentences[-1]}")

    model_shots = _local_llm_shots(brief, duration_seconds)
    if model_shots is not None:
        shots = model_shots
    else:
        selected = sentences[:min(5, max(3, len(sentences)))]
        titles = ("آغاز", "گسترش", "اوج", "جزئیات", "پایان")
        base, remainder = divmod(duration_seconds, len(selected))
        shots = tuple(
            Shot(i + 1, titles[i], _clean(sentence, 220), base + (1 if i < remainder else 0))
            for i, sentence in enumerate(selected)
        )
    return Storyboard(title=_clean(brief, 90), shots=shots,
                      total_seconds=sum(shot.duration_seconds for shot in shots))
