"""HTTP tests for the authenticated consolidated Dixon-Coles endpoint."""
from fastapi.testclient import TestClient

import app.main as main_mod


def test_dixon_coles_multi_market_endpoint_returns_markets_and_discloses_status():
    previous = dict(main_mod.app.dependency_overrides)
    main_mod.app.dependency_overrides[main_mod.require_auth] = lambda: None
    main_mod.app.dependency_overrides[main_mod.require_https] = lambda: None
    try:
        client = TestClient(main_mod.app)
        response = client.post(
            "/api/v1/engine/dixon-coles/multi-market",
            json={"home_expected_goals": 1.45, "away_expected_goals": 1.10, "rho": -0.05},
        )
        assert response.status_code == 200
        body = response.json()
        assert body["engine_version"] == "consolidated-dixon-coles-v1"
        assert body["training_status"] == "statistical_component_not_trained"
        assert body["validation_status"] == "not_established_by_this_endpoint"
        assert 0.0 <= body["probabilities"]["draw"] <= 1.0
        assert 0.0 <= body["probabilities"]["over_2_5"] <= 1.0
        assert len(body["top_correct_scores"]) > 0
    finally:
        main_mod.app.dependency_overrides.clear()
        main_mod.app.dependency_overrides.update(previous)


def test_dixon_coles_multi_market_endpoint_rejects_invalid_rates():
    previous = dict(main_mod.app.dependency_overrides)
    main_mod.app.dependency_overrides[main_mod.require_auth] = lambda: None
    main_mod.app.dependency_overrides[main_mod.require_https] = lambda: None
    try:
        client = TestClient(main_mod.app)
        response = client.post(
            "/api/v1/engine/dixon-coles/multi-market",
            json={"home_expected_goals": 0, "away_expected_goals": 1.1},
        )
        assert response.status_code == 422
    finally:
        main_mod.app.dependency_overrides.clear()
        main_mod.app.dependency_overrides.update(previous)


def test_dixon_coles_multi_market_endpoint_rejects_rho_that_creates_negative_tau():
    previous = dict(main_mod.app.dependency_overrides)
    main_mod.app.dependency_overrides[main_mod.require_auth] = lambda: None
    main_mod.app.dependency_overrides[main_mod.require_https] = lambda: None
    try:
        client = TestClient(main_mod.app)
        response = client.post(
            "/api/v1/engine/dixon-coles/multi-market",
            json={"home_expected_goals": 1.0, "away_expected_goals": 1.0, "rho": 2.0},
        )
        assert response.status_code == 422
        assert "negative low-score adjustment" in response.json()["detail"]
    finally:
        main_mod.app.dependency_overrides.clear()
        main_mod.app.dependency_overrides.update(previous)
