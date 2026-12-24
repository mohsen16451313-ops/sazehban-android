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
