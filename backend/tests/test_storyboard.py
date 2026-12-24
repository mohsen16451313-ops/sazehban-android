import pytest

from app.media.storyboard import create_storyboard


def test_storyboard_splits_prompt_and_preserves_requested_duration():
    result = create_storyboard(
        "نمای آغاز شهر. حرکت دوربین به میدان. پایان با نمایی از آسمان.",
        duration_seconds=12,
    )
    assert len(result.shots) == 3
    assert result.total_seconds == 12
    assert sum(shot.duration_seconds for shot in result.shots) == 12


def test_storyboard_rejects_empty_prompt():
    with pytest.raises(ValueError):
        create_storyboard("   ")


def test_storyboard_enforces_duration_bounds():
    with pytest.raises(ValueError):
        create_storyboard("یک سناریو", duration_seconds=5)


def test_storyboard_bounds_number_of_shots_and_keeps_total_duration():
    prompt = " ".join(f"صحنه شماره {i}." for i in range(1, 12))
    result = create_storyboard(prompt, duration_seconds=17)
    assert 3 <= len(result.shots) <= 5
    assert result.total_seconds == 17
    assert all(shot.duration_seconds >= 1 for shot in result.shots)


def test_storyboard_rejects_duration_over_limit():
    with pytest.raises(ValueError):
        create_storyboard("سناریوی آزمایشی", duration_seconds=31)



def test_short_single_sentence_still_creates_three_cinematic_shots():
    result = create_storyboard("یک نمای سینمایی از شیراز", duration_seconds=9)
    assert len(result.shots) == 3
    assert sum(shot.duration_seconds for shot in result.shots) == 9
