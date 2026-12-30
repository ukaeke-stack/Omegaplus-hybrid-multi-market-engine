"""Contract tests for the consolidated Dixon-Coles probability component.

These tests verify mathematical/API invariants only. They do not establish
forecast accuracy, training status, or out-of-sample validation.
"""
import math

import pytest

from omegaplus_engine.models.dixon_coles import dixon_coles_probabilities


def test_market_probabilities_are_finite_bounded_and_partition_1x2():
    result = dixon_coles_probabilities(1.45, 1.10, rho=-0.05)
    probabilities = result["probabilities"]

    assert set(("home_win", "draw", "away_win")).issubset(probabilities)
    assert math.isclose(
        probabilities["home_win"] + probabilities["draw"] + probabilities["away_win"],
        1.0,
        abs_tol=1e-8,
    )
    assert all(math.isfinite(value) and 0.0 <= value <= 1.0 for value in probabilities.values())


def test_over_and_under_markets_are_complements():
    probabilities = dixon_coles_probabilities(1.45, 1.10)["probabilities"]
    for line in ("0_5", "1_5", "2_5", "3_5", "4_5"):
        assert math.isclose(
            probabilities[f"over_{line}"] + probabilities[f"under_{line}"],
            1.0,
            abs_tol=1e-8,
        )


@pytest.mark.parametrize(
    ("home_xg", "away_xg", "rho"),
    [
        (0.0, 1.0, 0.0),
        (1.0, -0.1, 0.0),
        (float("nan"), 1.0, 0.0),
        (1.0, 1.0, float("inf")),
        (1.0, 1.0, 2.0),
    ],
)
def test_invalid_rates_or_negative_tau_adjustments_are_rejected(home_xg, away_xg, rho):
    with pytest.raises(ValueError):
        dixon_coles_probabilities(home_xg, away_xg, rho)
