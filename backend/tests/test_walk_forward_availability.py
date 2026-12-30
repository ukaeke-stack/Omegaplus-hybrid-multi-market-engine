from datetime import datetime, timezone

import pytest

from omegaplus_engine.validation.walk_forward import (
    HistoricalOver25Outcome,
    Over25Forecast,
    EvaluationWindow,
    evaluate_over25_walk_forward,
)


UTC = timezone.utc


def test_rejects_forecast_generated_before_model_fit_cutoff():
    kickoff = datetime(2026, 1, 10, 15, 0, tzinfo=UTC)
    outcome = HistoricalOver25Outcome(
        match_id="match-1",
        kickoff_utc=kickoff,
        result_available_at_utc=datetime(2026, 1, 10, 17, 0, tzinfo=UTC),
        over_2_5=True,
    )
    forecast = Over25Forecast(
        match_id="match-1",
        kickoff_utc=kickoff,
        forecast_generated_at_utc=datetime(2026, 1, 10, 14, 0, tzinfo=UTC),
        model_fit_cutoff_utc=datetime(2026, 1, 10, 14, 30, tzinfo=UTC),
        probability=0.6,
    )

    with pytest.raises(ValueError, match="generated before its model-fit cutoff"):
        evaluate_over25_walk_forward(
            [outcome],
            [forecast],
            [EvaluationWindow(
                start_utc=datetime(2026, 1, 10, 0, 0, tzinfo=UTC),
                end_utc=datetime(2026, 1, 11, 0, 0, tzinfo=UTC),
            )],
        )


def test_accepts_model_fit_cutoff_at_or_before_forecast_generation():
    kickoff = datetime(2026, 1, 10, 15, 0, tzinfo=UTC)
    outcome = HistoricalOver25Outcome(
        match_id="match-1",
        kickoff_utc=kickoff,
        result_available_at_utc=datetime(2026, 1, 10, 17, 0, tzinfo=UTC),
        over_2_5=True,
    )
    forecast = Over25Forecast(
        match_id="match-1",
        kickoff_utc=kickoff,
        forecast_generated_at_utc=datetime(2026, 1, 10, 14, 0, tzinfo=UTC),
        model_fit_cutoff_utc=datetime(2026, 1, 10, 13, 0, tzinfo=UTC),
        probability=0.6,
    )

    report = evaluate_over25_walk_forward(
        [outcome],
        [forecast],
        [EvaluationWindow(
            start_utc=datetime(2026, 1, 10, 13, 30, tzinfo=UTC),
            end_utc=datetime(2026, 1, 11, 0, 0, tzinfo=UTC),
        )],
    )
    assert report["windows"][0]["scored_forecasts"] == 1


def test_rejects_result_timestamp_at_or_before_kickoff():
    kickoff = datetime(2026, 1, 10, 15, 0, tzinfo=UTC)
    invalid_outcome = HistoricalOver25Outcome(
        match_id="match-1",
        kickoff_utc=kickoff,
        result_available_at_utc=kickoff,
        over_2_5=True,
    )

    with pytest.raises(ValueError, match="strictly after kickoff"):
        evaluate_over25_walk_forward(
            [invalid_outcome],
            [],
            [EvaluationWindow(
                start_utc=datetime(2026, 1, 10, 0, 0, tzinfo=UTC),
                end_utc=datetime(2026, 1, 11, 0, 0, tzinfo=UTC),
            )],
        )
