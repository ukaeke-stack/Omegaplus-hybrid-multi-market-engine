"""Strict chronology tests for model-training eligibility."""
from app.truth_engine import (
    CHRONO_STATISTICALLY_USABLE,
    CHRONO_TRAINING_ELIGIBLE,
    RawMatchInput,
    validate_and_classify,
)


def _finished_match(**overrides):
    values = {
        "provider": "TestProvider",
        "provider_match_id": "match-1",
        "competition": "Test League",
        "season": "2026",
        "home_team": "Home FC",
        "away_team": "Away FC",
        "match_status": "FT",
        "kickoff_timestamp": "2026-06-01T15:00:00Z",
        "ft_home": 2,
        "ft_away": 1,
        "source_observation_timestamp": "2026-06-01T10:00:00Z",
        "result_availability_timestamp": "2026-06-01T17:02:00Z",
    }
    values.update(overrides)
    return RawMatchInput(**values)


def test_pre_kickoff_observation_and_post_kickoff_result_are_training_eligible():
    valid, status, kickoff_epoch, errors = validate_and_classify(_finished_match())
    assert valid
    assert status == CHRONO_TRAINING_ELIGIBLE
    assert kickoff_epoch is not None
    assert errors == []


def test_historical_fetch_after_kickoff_is_not_training_eligible():
    valid, status, _, errors = validate_and_classify(
        _finished_match(source_observation_timestamp="2026-06-01T18:00:00Z")
    )
    assert valid
    assert status == CHRONO_STATISTICALLY_USABLE
    assert errors == []


def test_missing_result_availability_is_not_training_eligible():
    valid, status, _, errors = validate_and_classify(
        _finished_match(result_availability_timestamp=None)
    )
    assert valid
    assert status == CHRONO_STATISTICALLY_USABLE
    assert errors == []


def test_observation_at_kickoff_is_not_a_pre_match_snapshot():
    valid, status, _, errors = validate_and_classify(
        _finished_match(source_observation_timestamp="2026-06-01T15:00:00Z")
    )
    assert valid
    assert status == CHRONO_STATISTICALLY_USABLE
    assert errors == []
