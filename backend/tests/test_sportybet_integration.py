"""
Verification tests for Genuine SportyBet Nigeria Non-Staking Integration.

Explicitly distinguishes:
1. Deterministic mocked upstream SportyBet API transport tests (via httpx.MockTransport),
   verifying success cases, all failure modes, WAF challenge handling, no auto-retry on POST
   timeouts, idempotency, unsupported markets, inactive outcomes, and non-staking guarantees.
2. Live network probe test against https://www.sportybet.com/api/ng/factsCenter/popularAndSportList
   (non-staking GET check verifying the app reports live SportyBet status or AWS WAF block honestly).
"""

from __future__ import annotations

import os
import tempfile
from pathlib import Path
from typing import Any

import httpx
import pytest
from fastapi.testclient import TestClient

_TEST_TMP = Path(tempfile.mkdtemp(prefix="omega_sportybet_test_"))
os.environ["OMEGA_REGISTRY_DIR"] = str(_TEST_TMP)
os.environ["OMEGA_BACKEND_TOKEN"] = "test-omega-bearer-token-2026"
os.environ["DATABASE_URL"] = f"sqlite:///{_TEST_TMP / 'sportybet_test.db'}"
os.environ.setdefault("OMEGA_ENCRYPTION_KEY", "rH8dN1vQ2cX5zK9pM3bW7nF4jT6yL0gP8aE1sU5wY2M=")

from app import main as backend_main  # noqa: E402
from app.sportybet import SportyBetNigeriaClient  # noqa: E402

AUTH_HEADERS = {
    "Authorization": "Bearer test-omega-bearer-token-2026",
    "x-forwarded-proto": "https",
}


def _sample_events(future_ms: int = 4_102_444_800_000) -> list[dict[str, Any]]:
    """Returns realistic SportyBet Nigeria factsCenter upcoming events with verified UOF IDs."""
    return [
        {
            "eventId": "sr:match:500001",
            "homeTeamName": "Arsenal",
            "awayTeamName": "Manchester City",
            "estimateStartTime": future_ms,
            "status": 0,
            "matchStatus": "Not started",
            "markets": [
                {
                    "id": "1",
                    "specifier": "",
                    "status": 0,
                    "outcomes": [
                        {"id": "1", "odds": "2.45", "isActive": 1},
                        {"id": "2", "odds": "3.40", "isActive": 1},
                        {"id": "3", "odds": "2.80", "isActive": 1},
                    ],
                },
                {
                    "id": "10",
                    "specifier": "",
                    "status": 0,
                    "outcomes": [
                        {"id": "9", "odds": "1.42", "isActive": 1},
                        {"id": "10", "odds": "1.31", "isActive": 1},
                        {"id": "11", "odds": "1.55", "isActive": 1},
                    ],
                },
                {
                    "id": "18",
                    "specifier": "total=2.5",
                    "status": 0,
                    "outcomes": [
                        {"id": "12", "odds": "1.82", "isActive": 1},
                        {"id": "13", "odds": "2.00", "isActive": 1},
                    ],
                },
                {
                    "id": "29",
                    "specifier": "",
                    "status": 0,
                    "outcomes": [
                        {"id": "74", "odds": "1.68", "isActive": 1},
                        {"id": "76", "odds": "2.15", "isActive": 1},
                    ],
                },
            ],
        },
        {
            "eventId": "sr:match:500002",
            "homeTeamName": "Real Madrid",
            "awayTeamName": "Bayern Munich",
            "estimateStartTime": future_ms + 3_600_000,
            "status": 0,
            "matchStatus": "Not started",
            "markets": [
                {
                    "id": "1",
                    "specifier": "",
                    "status": 0,
                    "outcomes": [
                        {"id": "1", "odds": "2.10", "isActive": 1},
                        {"id": "2", "odds": "3.60", "isActive": 1},
                        {"id": "3", "odds": "3.20", "isActive": 0},  # Suspended away win
                    ],
                },
                {
                    "id": "11",
                    "specifier": "",
                    "status": 0,
                    "outcomes": [
                        {"id": "4", "odds": "1.58", "isActive": 1},
                        {"id": "5", "odds": "2.35", "isActive": 1},
                    ],
                },
            ],
        },
        {
            "eventId": "sr:match:500003",
            "homeTeamName": "Inter Milan",
            "awayTeamName": "AC Milan",
            "estimateStartTime": 1_700_000_000_000,  # Past kickoff (already started)
            "status": 0,
            "matchStatus": "Not started",
            "markets": [
                {
                    "id": "1",
                    "specifier": "",
                    "status": 0,
                    "outcomes": [{"id": "1", "odds": "2.05", "isActive": 1}],
                }
            ],
        },
    ]


def _make_mock_sportybet_client(
    handler,
    now_ms: int = 1_767_000_000_000,
    authorized_partner_mode: bool = True,
    partner_api_key: str = "mock-partner-key",
) -> SportyBetNigeriaClient:
    transport = httpx.MockTransport(handler)
    return SportyBetNigeriaClient(
        base_url="https://www.sportybet.com",
        client_factory=lambda: httpx.AsyncClient(transport=transport),
        min_request_interval_sec=0.0,
        now_ms_fn=lambda: now_ms,
        authorized_partner_mode=authorized_partner_mode,
        partner_api_key=partner_api_key,
    )


def test_mocked_single_and_multi_selection_booking_plus_readback():
    share_post_calls = []

    def handler(request: httpx.Request) -> httpx.Response:
        path = request.url.path
        if path == "/api/ng/factsCenter/popularAndSportList":
            return httpx.Response(200, json={"bizCode": 10000, "data": {"sportList": [{"id": "sr:sport:1"}]}})
        if path == "/api/ng/factsCenter/pcUpcomingEvents":
            return httpx.Response(200, json={"bizCode": 10000, "data": {"tournaments": [{"events": _sample_events()}]}})
        if path == "/api/ng/orders/share" and request.method == "POST":
            body = request.read().decode("utf-8")
            share_post_calls.append(body)
            return httpx.Response(
                200,
                json={
                    "bizCode": 10000,
                    "message": "Success",
                    "data": {
                        "shareCode": "BC9K27F",
                        "shareURL": "https://www.sportybet.com/ng/sport/football/?shareCode=BC9K27F",
                        "deadline": 4_102_444_800_000,
                        "outcomes": [
                            {"eventId": "sr:match:500001", "marketId": "1", "outcomeId": "1"},
                            {"eventId": "sr:match:500002", "marketId": "11", "outcomeId": "4"},
                        ],
                        "unavailableOutcomes": [],
                    },
                },
            )
        if path == "/api/ng/orders/share/BC9K27F" and request.method == "GET":
            return httpx.Response(
                200,
                json={
                    "bizCode": 10000,
                    "data": {
                        "shareCode": "BC9K27F",
                        "shareURL": "https://www.sportybet.com/ng/sport/football/?shareCode=BC9K27F",
                        "deadline": 4_102_444_800_000,
                        "outcomes": [{"eventId": "sr:match:500001", "marketId": "1", "outcomeId": "1"}],
                        "unavailableOutcomes": [],
                    },
                },
            )
        return httpx.Response(404, json={"bizCode": 404})

    orig = backend_main.sportybet_client
    backend_main.sportybet_client = _make_mock_sportybet_client(handler)
    try:
        client = TestClient(backend_main.app)

        st = client.get("/api/v1/sportybet/status", headers=AUTH_HEADERS)
        assert st.status_code == 200
        assert st.json()["available"] is True
        assert st.json()["authorized"] is True
        assert st.json()["admin_status"] == "Connected"

        # Multi-market validated slip (1X2 + Double Chance + Draw No Bet + Over 2.5 + BTTS)
        val_req = {
            "selections": [
                {
                    "fixture_id": "fx-101",
                    "home_team": "Arsenal",
                    "away_team": "Manchester City",
                    "kickoff_timestamp": "2100-01-01T00:00:00Z",
                    "market_name": "1X2",
                    "selection": "Home Win",
                },
                {
                    "fixture_id": "fx-101",
                    "home_team": "Arsenal",
                    "away_team": "Manchester City",
                    "kickoff_timestamp": "2100-01-01T00:00:00Z",
                    "market_name": "Over/Under 2.5",
                    "selection": "Over 2.5 Goals",
                },
                {
                    "fixture_id": "fx-101",
                    "home_team": "Arsenal",
                    "away_team": "Manchester City",
                    "kickoff_timestamp": "2100-01-01T00:00:00Z",
                    "market_name": "Both Teams To Score",
                    "selection": "BTTS Yes",
                },
                {
                    "fixture_id": "fx-102",
                    "home_team": "Real Madrid",
                    "away_team": "Bayern Munich",
                    "kickoff_timestamp": "2100-01-01T01:00:00Z",
                    "market_name": "Draw No Bet",
                    "selection": "Home DNB",
                },
            ]
        }
        val_resp = client.post("/api/v1/sportybet/validate", json=val_req, headers=AUTH_HEADERS)
        assert val_resp.status_code == 200
        vjson = val_resp.json()
        assert vjson["all_valid"] is True
        assert vjson["combined_odds"] == round(2.45 * 1.82 * 1.68 * 1.58, 2)
        # Never uses OmegaPlus fixture_id as SportyBet eventId:
        assert all(r["event_id"].startswith("sr:match:") for r in vjson["results"])

        # Create booking code with idempotency key
        idem_key = f"idem-slip-{os.getpid()}-{id(val_req)}"
        import uuid as _uuid
        idem_key = f"idem-slip-{_uuid.uuid4().hex[:10]}"
        create_resp = client.post(
            "/api/v1/sportybet/booking-code",
            json={
                "selections": [val_req["selections"][0], val_req["selections"][3]],
                "idempotency_key": idem_key,
            },
            headers=AUTH_HEADERS,
        )
        assert create_resp.status_code == 200
        cjson = create_resp.json()
        assert cjson["share_code"] == "BC9K27F"
        assert cjson["share_url"] == "https://www.sportybet.com/ng/sport/football/?shareCode=BC9K27F"
        assert cjson["idempotent_replay"] is False
        assert len(share_post_calls) == 1

        # Idempotent replay does NOT call SportyBet POST a second time
        replay_resp = client.post(
            "/api/v1/sportybet/booking-code",
            json={
                "selections": [val_req["selections"][0], val_req["selections"][3]],
                "idempotency_key": idem_key,
            },
            headers=AUTH_HEADERS,
        )
        assert replay_resp.status_code == 200
        assert replay_resp.json()["idempotent_replay"] is True
        assert len(share_post_calls) == 1

        # Read-back check
        rb = client.get("/api/v1/sportybet/booking-code/BC9K27F", headers=AUTH_HEADERS)
        assert rb.status_code == 200
        assert rb.json()["share_code"] == "BC9K27F"

        # DB persistence check
        hist = client.get("/api/v1/sportybet/bookings", headers=AUTH_HEADERS)
        assert hist.status_code == 200
        assert any(b["share_code"] == "BC9K27F" for b in hist.json()["bookings"])
    finally:
        backend_main.sportybet_client = orig


def test_mocked_validation_rejects_unsupported_missing_inactive_started_and_duplicate():
    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/api/ng/factsCenter/pcUpcomingEvents":
            return httpx.Response(200, json={"bizCode": 10000, "data": {"tournaments": [{"events": _sample_events()}]}})
        if request.url.path == "/api/ng/factsCenter/event":
            return httpx.Response(200, json={"bizCode": 10000, "data": _sample_events()[0]})
        return httpx.Response(404, json={})

    orig = backend_main.sportybet_client
    backend_main.sportybet_client = _make_mock_sportybet_client(handler)
    try:
        client = TestClient(backend_main.app)
        resp = client.post(
            "/api/v1/sportybet/validate",
            json={
                "selections": [
                    # 1. Valid
                    {
                        "fixture_id": "fx-101",
                        "home_team": "Arsenal",
                        "away_team": "Man City",
                        "market_name": "Double Chance",
                        "selection": "1X (Home or Draw)",
                    },
                    # 2. Duplicate market on same event
                    {
                        "fixture_id": "fx-101",
                        "home_team": "Arsenal",
                        "away_team": "Manchester City",
                        "market_name": "Double Chance",
                        "selection": "12 (Home or Away)",
                    },
                    # 3. Unsupported market (no unverified mapping allowed)
                    {
                        "fixture_id": "fx-101",
                        "home_team": "Arsenal",
                        "away_team": "Manchester City",
                        "market_name": "Correct Score",
                        "selection": "2-1",
                    },
                    # 4. Event not found
                    {
                        "fixture_id": "fx-999",
                        "home_team": "Nonexistent FC",
                        "away_team": "Ghost United",
                        "market_name": "1X2",
                        "selection": "Home Win",
                    },
                    # 5. Suspended/inactive outcome (isActive == 0)
                    {
                        "fixture_id": "fx-102",
                        "home_team": "Real Madrid",
                        "away_team": "Bayern Munich",
                        "market_name": "1X2",
                        "selection": "Away Win",
                    },
                    # 6. Event already started
                    {
                        "fixture_id": "fx-104",
                        "home_team": "Inter Milan",
                        "away_team": "AC Milan",
                        "market_name": "1X2",
                        "selection": "Home Win",
                    },
                    # 7. Market absent on matched event (Over 1.5 absent in fixture 101 sample)
                    {
                        "fixture_id": "fx-101",
                        "home_team": "Arsenal",
                        "away_team": "Manchester City",
                        "market_name": "Over/Under 1.5",
                        "selection": "Over 1.5 Goals",
                    },
                ]
            },
            headers=AUTH_HEADERS,
        )
        assert resp.status_code == 200
        res = resp.json()
        assert res["all_valid"] is False
        codes = [r["error_code"] for r in res["results"]]
        assert codes == [
            None,
            "DUPLICATE_SELECTION",
            "UNSUPPORTED_MARKET",
            "EVENT_NOT_FOUND",
            "OUTCOME_INACTIVE",
            "EVENT_STARTED",
            "MARKET_UNAVAILABLE",
        ]
    finally:
        backend_main.sportybet_client = orig


def test_mocked_share_unavailable_outcomes_bizcode_waf_and_timeout_no_retry():
    # 1) unavailableOutcomes in /orders/share response
    def handler_unavail(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/api/ng/factsCenter/pcUpcomingEvents":
            return httpx.Response(200, json={"bizCode": 10000, "data": {"tournaments": [{"events": _sample_events()}]}})
        return httpx.Response(
            200,
            json={
                "bizCode": 10000,
                "data": {
                    "shareCode": "",
                    "unavailableOutcomes": [{"eventId": "sr:match:500001", "marketId": "1", "outcomeId": "1"}],
                },
            },
        )

    orig = backend_main.sportybet_client
    client = TestClient(backend_main.app)
    try:
        backend_main.sportybet_client = _make_mock_sportybet_client(handler_unavail)
        r1 = client.post(
            "/api/v1/sportybet/booking-code",
            json={
                "selections": [
                    {
                        "fixture_id": "fx-101",
                        "home_team": "Arsenal",
                        "away_team": "Manchester City",
                        "market_name": "1X2",
                        "selection": "Home Win",
                    }
                ]
            },
            headers=AUTH_HEADERS,
        )
        assert r1.status_code == 422
        assert r1.json()["status_code"] == "UNAVAILABLE_OUTCOMES"
        assert len(r1.json()["unavailable_outcomes"]) == 1

        # 2) POST timeout NEVER auto-retries!
        post_attempts = 0

        def handler_timeout(request: httpx.Request) -> httpx.Response:
            nonlocal post_attempts
            if request.url.path == "/api/ng/factsCenter/pcUpcomingEvents":
                return httpx.Response(200, json={"bizCode": 10000, "data": {"tournaments": [{"events": _sample_events()}]}})
            post_attempts += 1
            raise httpx.ReadTimeout("Simulated read timeout during orders/share")

        backend_main.sportybet_client = _make_mock_sportybet_client(handler_timeout)
        r2 = client.post(
            "/api/v1/sportybet/booking-code",
            json={
                "selections": [
                    {
                        "fixture_id": "fx-101",
                        "home_team": "Arsenal",
                        "away_team": "Manchester City",
                        "market_name": "1X2",
                        "selection": "Home Win",
                    }
                ]
            },
            headers=AUTH_HEADERS,
        )
        assert r2.status_code == 504
        assert r2.json()["status_code"] == "UNCERTAIN_TIMEOUT"
        assert r2.json()["uncertain_timeout"] is True
        assert post_attempts == 1, "POST /orders/share must NEVER be auto-retried on timeout"

        # 3) AWS WAF challenge (HTTP 202 x-amzn-waf-action: challenge)
        def handler_waf(request: httpx.Request) -> httpx.Response:
            return httpx.Response(202, headers={"x-amzn-waf-action": "challenge"}, content=b"")

        backend_main.sportybet_client = _make_mock_sportybet_client(handler_waf)
        r3 = client.get("/api/v1/sportybet/status", headers=AUTH_HEADERS)
        assert r3.status_code == 200
        assert r3.json()["available"] is False
        assert r3.json()["waf_challenge_detected"] is True
        assert r3.json()["status_code"] == "WAF_CHALLENGE"

        # 4) Rejects credential/staking extra fields strictly
        r4 = client.post(
            "/api/v1/sportybet/booking-code",
            json={
                "selections": [
                    {
                        "fixture_id": "fx-101",
                        "home_team": "Arsenal",
                        "away_team": "Manchester City",
                        "market_name": "1X2",
                        "selection": "Home Win",
                    }
                ],
                "password": "should-never-be-accepted",
            },
            headers=AUTH_HEADERS,
        )
        assert r4.status_code == 422
    finally:
        backend_main.sportybet_client = orig


def test_public_sportybet_api_mode_allows_non_staking_booking_without_partner_key(monkeypatch):
    """The previous OMEGAPLUS public API flow must not be blocked by a partner-key-only gate."""
    monkeypatch.setenv("SPORTYBET_PUBLIC_API_ENABLED", "true")
    post_called = False

    def handler(request: httpx.Request) -> httpx.Response:
        nonlocal post_called
        if request.url.path == "/api/ng/factsCenter/popularAndSportList":
            return httpx.Response(200, json={"bizCode": 10000, "data": {"sportList": [{"id": "sr:sport:1"}]}})
        if request.url.path == "/api/ng/factsCenter/pcUpcomingEvents":
            return httpx.Response(200, json={"bizCode": 10000, "data": {"tournaments": [{"events": _sample_events()}]}})
        if request.url.path == "/api/ng/orders/share" and request.method == "POST":
            post_called = True
            return httpx.Response(200, json={"bizCode": 10000, "data": {"shareCode": "LIVEFLOW1", "outcomes": []}})
        return httpx.Response(404, json={})

    orig = backend_main.sportybet_client
    backend_main.sportybet_client = _make_mock_sportybet_client(
        handler, authorized_partner_mode=False, partner_api_key=""
    )
    client = TestClient(backend_main.app)
    try:
        status = client.get("/api/v1/sportybet/status", headers=AUTH_HEADERS)
        assert status.status_code == 200
        assert status.json()["available"] is True
        assert status.json()["admin_status"] == "Connected"
        assert status.json()["partner_credentials_configured"] is False

        payload = {"selections": [{
            "fixture_id": "fx-101", "home_team": "Arsenal", "away_team": "Manchester City",
            "market_name": "1X2", "selection": "Home Win",
        }]}
        validation = client.post("/api/v1/sportybet/validate", json=payload, headers=AUTH_HEADERS)
        assert validation.status_code == 200
        assert validation.json()["all_valid"] is True

        created = client.post("/api/v1/sportybet/booking-code", json=payload, headers=AUTH_HEADERS)
        assert created.status_code == 200
        assert created.json()["share_code"] == "LIVEFLOW1"
        assert post_called is True
    finally:
        backend_main.sportybet_client = orig


def test_public_sportybet_api_can_be_disabled_explicitly(monkeypatch):
    monkeypatch.setenv("SPORTYBET_PUBLIC_API_ENABLED", "false")
    client = TestClient(backend_main.app)
    orig = backend_main.sportybet_client
    backend_main.sportybet_client = _make_mock_sportybet_client(
        lambda request: httpx.Response(200, json={"bizCode": 10000}),
        authorized_partner_mode=False, partner_api_key=""
    )
    try:
        status = client.get("/api/v1/sportybet/status", headers=AUTH_HEADERS)
        assert status.status_code == 200
        assert status.json()["available"] is False
        assert status.json()["status_code"] == "ACCESS_RESTRICTED"
        payload = {"selections": [{
            "fixture_id": "fx-101", "home_team": "Arsenal", "away_team": "Manchester City",
            "market_name": "1X2", "selection": "Home Win",
        }]}
        response = client.post("/api/v1/sportybet/booking-code", json=payload, headers=AUTH_HEADERS)
        assert response.status_code == 403
    finally:
        backend_main.sportybet_client = orig

def test_direct_api_mode_does_not_require_partner_credentials_and_redacts_optional_key(monkeypatch):
    """Partner credentials are optional; upstream 401/WAF/service errors remain visible."""
    import asyncio

    monkeypatch.setenv("SPORTYBET_PUBLIC_API_ENABLED", "true")
    client = TestClient(backend_main.app)
    orig = backend_main.sportybet_client
    try:
        # A reachable public endpoint must not be blocked for lack of a partner key.
        backend_main.sportybet_client = _make_mock_sportybet_client(
            lambda request: httpx.Response(200, json={"bizCode": 10000, "data": {"sportList": []}}),
            authorized_partner_mode=False,
            partner_api_key="",
        )
        connected = client.get("/api/v1/sportybet/status", headers=AUTH_HEADERS)
        assert connected.status_code == 200
        assert connected.json()["available"] is True
        assert connected.json()["admin_status"] == "Connected"
        assert connected.json()["partner_credentials_configured"] is False

        # Real upstream authentication failures are still surfaced honestly.
        backend_main.sportybet_client = _make_mock_sportybet_client(
            lambda request: httpx.Response(401, json={}),
            authorized_partner_mode=False,
            partner_api_key="",
        )
        auth_failure = client.get("/api/v1/sportybet/status", headers=AUTH_HEADERS)
        assert auth_failure.json()["admin_status"] == "Authentication required"

        backend_main.sportybet_client = _make_mock_sportybet_client(
            lambda request: httpx.Response(503, json={}),
            authorized_partner_mode=False,
            partner_api_key="",
        )
        unavailable = client.get("/api/v1/sportybet/status", headers=AUTH_HEADERS)
        assert unavailable.json()["admin_status"] == "Service unavailable"

        # Optional credentials are redacted if a future authorized partner transport is configured.
        secret = "sb_partner_super_secret_9911"
        c_with_key = SportyBetNigeriaClient(
            base_url="https://partner.sportybet.example",
            authorized_partner_mode=True,
            partner_api_key=secret,
        )
        async_client = c_with_key._build_client()
        try:
            assert async_client.headers["X-SportyBet-Partner-Key"] == secret
            assert async_client.headers["Authorization"] == f"Bearer {secret}"
        finally:
            asyncio.run(async_client.aclose())
        assert secret not in c_with_key._redact(f"error sending {secret}")
    finally:
        backend_main.sportybet_client = orig


def test_live_non_staking_sportybet_probe_reports_honest_status():
    """Live GET probe; accepts reachable public API or accurately reported WAF/network restriction."""
    import asyncio

    live_client = SportyBetNigeriaClient(
        base_url="https://www.sportybet.com",
        min_request_interval_sec=0.0,
        authorized_partner_mode=False,
        partner_api_key="",
    )
    status = asyncio.run(live_client.check_status())
    assert status.admin_status in {"Connected", "Access restricted", "Service unavailable"}
    if status.available:
        assert status.status_code == "AVAILABLE"
    else:
        assert status.status_code in {
            "ACCESS_RESTRICTED", "WAF_CHALLENGE", "NETWORK_UNREACHABLE",
            "SERVICE_UNAVAILABLE", "UPSTREAM_HTTP_ERROR", "INVALID_UPSTREAM_RESPONSE",
        }
