"""Production prediction route must not publish caller-injected or untrained xG."""
from unittest.mock import patch

from fastapi.testclient import TestClient

import app.main as main_mod


def _client():
    main_mod.app.dependency_overrides[main_mod.require_auth] = lambda: None
    main_mod.app.dependency_overrides[main_mod.require_https] = lambda: None
    return TestClient(main_mod.app)


def test_prediction_route_rejects_caller_supplied_expected_goals():
    previous = dict(main_mod.app.dependency_overrides)
    try:
        client = _client()
        response = client.post(
            "/api/v1/predictions/generate",
            json={
                "fixture_id": "fixture-xg-override",
                "competition": "Premier League",
                "home_team": "Arsenal",
                "away_team": "Chelsea",
                "home_xg": 1.7,
                "away_xg": 0.9,
                "persist": True,
            },
        )
        assert response.status_code == 422
        assert "Caller-supplied expected goals are not accepted" in response.json()["detail"]
    finally:
        main_mod.app.dependency_overrides.clear()
        main_mod.app.dependency_overrides.update(previous)


def test_prediction_route_blocks_when_no_trained_champion_exists():
    previous = dict(main_mod.app.dependency_overrides)
    try:
        client = _client()
        with patch.object(main_mod.registry, "get_champion", return_value=None):
            response = client.post(
                "/api/v1/predictions/generate",
                json={
                    "fixture_id": "fixture-no-champion",
                    "competition": "Premier League",
                    "home_team": "Arsenal",
                    "away_team": "Chelsea",
                    "persist": True,
                },
            )
        assert response.status_code == 424
        assert "No trained champion model is available" in response.json()["detail"]
    finally:
        main_mod.app.dependency_overrides.clear()
        main_mod.app.dependency_overrides.update(previous)


def test_training_route_rejects_caller_supplied_samples():
    previous = dict(main_mod.app.dependency_overrides)
    try:
        client = _client()
        response = client.post(
            "/api/v1/models/train",
            json={
                "model_name": "Injected-Sample-Test",
                "samples": [
                    {
                        "match_id": "invented-match",
                        "kickoff_epoch": 1780000000,
                        "home_team": "Arsenal",
                        "away_team": "Chelsea",
                        "home_goals": 2,
                        "away_goals": 0,
                        "league": "Premier League",
                    }
                ],
            },
        )
        assert response.status_code == 422
        assert "Caller-supplied training samples are not accepted" in response.json()["detail"]
    finally:
        main_mod.app.dependency_overrides.clear()
        main_mod.app.dependency_overrides.update(previous)
