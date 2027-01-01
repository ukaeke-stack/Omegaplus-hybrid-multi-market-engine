"""
OMEGAPLUS HYBRID — Production FastAPI Backend.

Provides:
- Authenticated HTTPS-only API-Football v3 credential vault (Fernet encrypted).
- Backend-owned API-Football proxy & typed discovery endpoints (countries, leagues,
  seasons, teams, fixtures, standings, statistics, events, lineups, injuries, odds).
- Football Data Truth Engine (5-stage separation, strict timestamp gating, dedup).
- Multi-market probability engine with strict non-goal data gating.
- Append-only prediction vault & market-specific settlement engine with ROI.
- Progressive 9-family ML catalog, Dixon-Coles rho tuning, walk-forward evaluation,
  controlled champion/challenger promotion & rollback.
- Unified PostgreSQL 16 (production) / SQLite (local dev/test) DB with migrations,
  idempotent execution locks, structured redacted JSON logging, and admin overview.
"""

from __future__ import annotations

import asyncio
import json
import hmac
import math
import os
import time
import uuid
from datetime import datetime, timezone
from contextlib import asynccontextmanager
from typing import Any, List, Optional

import httpx
from fastapi import Depends, FastAPI, Header, HTTPException, Query, Request
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, Field

from omegaplus_engine.models.dixon_coles import dixon_coles_probabilities

from .credentials import BackendCredentialVault, redact_secret
from .db import OmegaDatabase
from .logging_utils import get_logger, redact_log_text
from .markets import AuxiliaryStatsInput, generate_multi_market_predictions, monte_carlo_1x2
from .ml_pipeline import (
    MatchSample,
    ModelRegistry,
    build_model_catalog_status,
    compute_roi_pct,
    detect_optional_ml_engines,
    predict_1x2_probs,
    predict_expected_goals,
    walk_forward_evaluate,
)
from .settlement import persist_predictions_append_only, run_settlement_pass
from .sportybet import (
    SPORTYBET_ORIGIN,
    SportyBetError,
    SportyBetNigeriaClient,
    SportyBetSelectionInput,
)
from .truth_engine import (
    CHRONO_TRAINING_ELIGIBLE,
    RawMatchInput,
    ingest_matches,
)
from .training_eligibility import canonical_row_is_trainable
from .prediction_eligibility import validate_pre_match_fixture
from .model_provenance import build_training_lineage, encode_training_lineage, prediction_provenance
from .public_fixtures import fetch_public_fixtures, public_competitions

logger = get_logger("omegaplus.api")

registry = ModelRegistry()
db = OmegaDatabase()
db.run_migrations()
vault = BackendCredentialVault(db=db)
sportybet_client = SportyBetNigeriaClient(
    base_url=os.environ.get("SPORTYBET_API_BASE_URL") or os.environ.get("SPORTYBET_PARTNER_BASE_URL") or os.environ.get("SPORTYBET_BASE_URL", SPORTYBET_ORIGIN)
)


async def _background_scheduler_loop() -> None:
    interval = max(300, int(os.environ.get("OMEGA_SCHEDULER_INTERVAL_SECONDS", "21600")))
    logger.info("Background scheduler loop started (interval=%ss)", interval)
    while True:
        await asyncio.sleep(interval)
        try:
            await _run_scheduled_cycle(source="in_process_scheduler")
        except asyncio.CancelledError:
            logger.info("Background scheduler loop cancelled cleanly")
            raise
        except Exception as exc:
            logger.error("Scheduler cycle error: %s", redact_log_text(str(exc)))


@asynccontextmanager
async def lifespan(_app: FastAPI):
    task: Optional[asyncio.Task] = None
    enabled = os.environ.get("OMEGA_SCHEDULER_ENABLED", "false").lower() == "true"
    if enabled:
        task = asyncio.create_task(_background_scheduler_loop())
    try:
        yield
    finally:
        if task is not None:
            task.cancel()
            try:
                await task
            except asyncio.CancelledError:
                pass


app = FastAPI(title="OMEGAPLUS HYBRID ML & Proxy Backend", version="2.1.0", lifespan=lifespan)

API_FOOTBALL_BASE = "https://v3.football.api-sports.io"

ALLOWED_PROXY_ENDPOINTS = {
    "status",
    "countries",
    "leagues",
    "leagues/seasons",
    "teams",
    "fixtures",
    "fixtures/statistics",
    "fixtures/events",
    "fixtures/lineups",
    "fixtures/headtohead",
    "injuries",
    "standings",
    "odds",
}


def require_https(request: Request) -> None:
    if os.environ.get("OMEGA_ALLOW_INSECURE_LOCAL", "").lower() == "true":
        return
    forwarded = request.headers.get("x-forwarded-proto", "").lower()
    scheme = (forwarded.split(",")[0].strip() if forwarded else request.url.scheme.lower())
    if scheme != "https":
        raise HTTPException(
            status_code=400,
            detail="HTTPS is required for credential management endpoints.",
        )


def require_auth(authorization: Optional[str] = Header(default=None)) -> None:
    expected = os.environ.get("OMEGA_BACKEND_TOKEN", "").strip()
    if not expected:
        raise HTTPException(status_code=503, detail="OMEGA_BACKEND_TOKEN not configured on server.")
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Missing bearer token.")
    token = authorization.removeprefix("Bearer ").strip()
    if not hmac.compare_digest(token, expected):
        raise HTTPException(status_code=403, detail="Invalid bearer token.")


class CredentialPayload(BaseModel):
    api_key: str


class SamplePayload(BaseModel):
    match_id: str
    kickoff_epoch: int
    home_team: str
    away_team: str
    home_goals: int
    away_goals: int
    league: str = "Unknown"


class RawMatchPayload(BaseModel):
    provider: str = "API-Football v3"
    provider_match_id: str
    competition: str
    season: str = "2026"
    home_team: str
    away_team: str
    match_status: str = "UPCOMING"
    kickoff_timestamp: Optional[str] = None
    match_date: Optional[str] = None
    ft_home: Optional[int] = None
    ft_away: Optional[int] = None
    ht_home: Optional[int] = None
    ht_away: Optional[int] = None
    corners_home: Optional[int] = None
    corners_away: Optional[int] = None
    cards_home: Optional[int] = None
    cards_away: Optional[int] = None
    shots_home: Optional[int] = None
    shots_away: Optional[int] = None
    shots_on_target_home: Optional[int] = None
    shots_on_target_away: Optional[int] = None
    odds_home: Optional[float] = None
    odds_draw: Optional[float] = None
    odds_away: Optional[float] = None
    source_observation_timestamp: Optional[str] = None
    result_availability_timestamp: Optional[str] = None
    source_version: str = "1.0"
    data_provenance: Optional[str] = None


class DatasetIngestRequest(BaseModel):
    source_name: str
    source_version: str = "1.0"
    samples: List[SamplePayload] = []
    matches: List[RawMatchPayload] = []


class TrainRequest(BaseModel):
    model_name: str = "Omega-Poisson-DixonColes"
    samples: List[SamplePayload] = []


class PredictRequest(BaseModel):
    competition: Optional[str] = None
    home_team: str
    away_team: str


class AuxStatsPayload(BaseModel):
    ht_home_xg: Optional[float] = None
    ht_away_xg: Optional[float] = None
    ht_sample_count: int = 0
    corners_home_avg: Optional[float] = None
    corners_away_avg: Optional[float] = None
    corners_sample_count: int = 0
    cards_home_avg: Optional[float] = None
    cards_away_avg: Optional[float] = None
    cards_sample_count: int = 0
    shots_home_avg: Optional[float] = None
    shots_away_avg: Optional[float] = None
    shots_sample_count: int = 0
    sot_home_avg: Optional[float] = None
    sot_away_avg: Optional[float] = None
    sot_sample_count: int = 0


class MultiMarketModelRequest(BaseModel):
    home_expected_goals: float = Field(gt=0, le=100)
    away_expected_goals: float = Field(gt=0, le=100)
    rho: float = 0.0


class GeneratePredictionsRequest(BaseModel):
    fixture_id: str
    competition: str
    home_team: str
    away_team: str
    kickoff_timestamp: Optional[str] = None
    home_xg: Optional[float] = None
    away_xg: Optional[float] = None
    data_provenance: str = "Backend Dixon-Coles Engine"
    sample_count: int = 0
    aux: Optional[AuxStatsPayload] = None
    odds_home: Optional[float] = None
    odds_draw: Optional[float] = None
    odds_away: Optional[float] = None
    persist: bool = True
    include_monte_carlo: bool = False


def _parse_int_header(val: Optional[str]) -> Optional[int]:
    if not val:
        return None
    try:
        return int(val.strip())
    except ValueError:
        return None


def _record_audit_both(category: str, message: str, status: str = "ok", operator: str = "system", secret: Optional[str] = None) -> None:
    safe = redact_log_text(message, [secret] if secret else None)
    registry.record_audit(category, safe, status)
    try:
        db.record_audit(category, safe, status, operator=operator)
    except Exception as exc:
        logger.warning("Failed writing audit log to DB: %s", redact_log_text(str(exc)))


async def _probe_api_football_status(raw_key: str) -> tuple[bool, str, Optional[str], Optional[int], Optional[int]]:
    try:
        async with httpx.AsyncClient(timeout=12.0) as client:
            resp = await client.get(
                f"{API_FOOTBALL_BASE}/status",
                headers={"x-apisports-key": raw_key},
            )
        remaining = _parse_int_header(resp.headers.get("x-ratelimit-requests-remaining"))
        limit = _parse_int_header(resp.headers.get("x-ratelimit-requests-limit"))
        if resp.status_code in (401, 403):
            return False, f"API-Football rejected credential (HTTP {resp.status_code}).", None, remaining, limit
        if resp.status_code == 429:
            return False, "API-Football rate limit exceeded (HTTP 429).", None, remaining, limit
        if resp.status_code >= 400:
            return False, f"API-Football returned HTTP {resp.status_code}.", None, remaining, limit

        payload = resp.json()
        errors = payload.get("errors")
        if errors and ((isinstance(errors, list) and len(errors) > 0) or (isinstance(errors, dict) and len(errors) > 0)):
            safe = redact_secret(str(errors), raw_key)
            return False, f"API-Football status error: {safe}", None, remaining, limit

        response_obj = payload.get("response") or {}
        sub = response_obj.get("subscription") or {}
        reqs = response_obj.get("requests") or {}
        plan = sub.get("plan")
        if remaining is None and reqs.get("limit_day") is not None and reqs.get("current") is not None:
            remaining = max(0, int(reqs["limit_day"]) - int(reqs["current"]))
            limit = int(reqs["limit_day"])
        return True, "Connected to API-Football v3.", plan, remaining, limit
    except Exception as exc:
        safe = redact_secret(str(exc), raw_key)
        return False, f"Failed reaching API-Football /status: {safe}", None, None, None


async def _fetch_api_football_json(endpoint_path: str, params: dict[str, Any]) -> tuple[dict[str, Any], Optional[int], Optional[int]]:
    raw_key = vault.get_decrypted_key()
    if not raw_key:
        raise HTTPException(status_code=424, detail="API-Football credential is not configured on backend.")
    if endpoint_path not in ALLOWED_PROXY_ENDPOINTS:
        raise HTTPException(status_code=400, detail="Unsupported proxy endpoint.")
    url = f"{API_FOOTBALL_BASE}/{endpoint_path}"
    last_exc: Optional[Exception] = None
    for attempt in range(3):
        try:
            async with httpx.AsyncClient(timeout=15.0) as client:
                resp = await client.get(
                    url,
                    params={k: v for k, v in params.items() if v is not None and v != ""},
                    headers={"x-apisports-key": raw_key},
                )
            rem = _parse_int_header(resp.headers.get("x-ratelimit-requests-remaining"))
            lim = _parse_int_header(resp.headers.get("x-ratelimit-requests-limit"))
            if rem is not None or lim is not None:
                vault.update_test_telemetry(
                    success=resp.status_code < 400,
                    error_message=None if resp.status_code < 400 else f"HTTP {resp.status_code}",
                    secret_to_redact=raw_key,
                    rate_limit_remaining=rem,
                    rate_limit_limit=lim,
                )
            if resp.status_code in (500, 502, 503, 504) and attempt < 2:
                continue
            _record_audit_both(
                "api_proxy",
                f"GET /{endpoint_path} -> HTTP {resp.status_code}",
                "ok" if resp.status_code < 400 else "warn",
                secret=raw_key,
            )
            if resp.status_code >= 400:
                raise HTTPException(status_code=resp.status_code, detail=f"API-Football returned HTTP {resp.status_code}.")
            return resp.json(), rem, lim
        except HTTPException:
            raise
        except Exception as exc:
            last_exc = exc
            if attempt < 2:
                continue
    safe = redact_secret(str(last_exc), raw_key)
    _record_audit_both("api_proxy", f"Proxy error GET /{endpoint_path}: {safe}", "error", secret=raw_key)
    raise HTTPException(status_code=502, detail="Upstream provider request failed.")


# --- Health & Readiness ---
@app.get("/health")
def health():
    status = vault.get_status()
    db_health = db.health_check()
    return {
        "status": "ok",
        "version": "2.1.0",
        "engines": detect_optional_ml_engines(),
        "encryption_configured": vault.cipher is not None,
        "api_football_configured": status.configured,
        "postgres_configured": db.is_postgres,
        "database_engine": db_health["engine"],
        "database_healthy": db_health["healthy"],
    }


@app.get("/ready")
def ready():
    db_health = db.health_check()
    if not db_health["healthy"]:
        raise HTTPException(status_code=503, detail=f"Database not ready: {db_health['last_error']}")
    return {
        "status": "ready",
        "version": "2.1.0",
        "database": db_health,
        "encryption_configured": vault.cipher is not None,
        "auth_configured": bool(os.environ.get("OMEGA_BACKEND_TOKEN", "").strip()),
        "api_football_configured": vault.get_status().configured,
    }


# --- Admin Credential Vault ---
@app.post(
    "/api/v1/admin/providers/api-football/credentials",
    dependencies=[Depends(require_https), Depends(require_auth)],
)
async def save_admin_api_football_credentials(payload: CredentialPayload):
    raw_key = (payload.api_key or "").strip()
    try:
        vault.save_credential(raw_key)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc))
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=str(exc))

    ok, msg, plan, rem, lim = await _probe_api_football_status(raw_key)
    updated = vault.update_test_telemetry(
        success=ok,
        error_message=None if ok else msg,
        secret_to_redact=raw_key,
        subscription_plan=plan,
        rate_limit_remaining=rem,
        rate_limit_limit=lim,
    )
    _record_audit_both(
        "credential_vault",
        f"Admin saved encrypted API-Football credential (masked: {updated.masked_preview}). Test ok={ok}.",
        "ok" if ok else "warn",
        operator="admin",
        secret=raw_key,
    )
    return {
        "stored": True,
        "test_passed": ok,
        "message": msg,
        "status": updated.to_public_dict(),
    }


@app.post(
    "/api/v1/admin/providers/api-football/test",
    dependencies=[Depends(require_https), Depends(require_auth)],
)
async def test_admin_api_football_connection():
    raw_key = vault.get_decrypted_key()
    if not raw_key:
        raise HTTPException(status_code=424, detail="API-Football credential is not configured on backend.")
    ok, msg, plan, rem, lim = await _probe_api_football_status(raw_key)
    updated = vault.update_test_telemetry(
        success=ok,
        error_message=None if ok else msg,
        secret_to_redact=raw_key,
        subscription_plan=plan,
        rate_limit_remaining=rem,
        rate_limit_limit=lim,
    )
    _record_audit_both("credential_vault", f"Admin tested API-Football connection: ok={ok}.", "ok" if ok else "warn", operator="admin", secret=raw_key)
    return {"test_passed": ok, "message": msg, "status": updated.to_public_dict()}


@app.get(
    "/api/v1/admin/providers/api-football/status",
    dependencies=[Depends(require_https), Depends(require_auth)],
)
def get_admin_api_football_status():
    return vault.get_status().to_public_dict()


@app.delete(
    "/api/v1/admin/providers/api-football/credentials",
    dependencies=[Depends(require_https), Depends(require_auth)],
)
def delete_admin_api_football_credentials():
    removed = vault.remove_credential()
    _record_audit_both("credential_vault", "Admin removed encrypted API-Football credential from backend vault.", "ok", operator="admin")
    return {"removed": removed, "status": vault.get_status().to_public_dict()}


@app.post(
    "/api/v1/credentials/api-football",
    dependencies=[Depends(require_https), Depends(require_auth)],
)
async def store_api_football_key_legacy(payload: CredentialPayload):
    return await save_admin_api_football_credentials(payload)


# --- Raw & Typed API-Football Proxy Routes ---
@app.get("/api/v1/proxy/{endpoint_path:path}", dependencies=[Depends(require_https), Depends(require_auth)])
async def proxy_api_football(endpoint_path: str, request: Request):
    data, _, _ = await _fetch_api_football_json(endpoint_path, dict(request.query_params))
    return data


@app.get("/api/v1/providers/api-football/countries", dependencies=[Depends(require_https), Depends(require_auth)])
async def af_countries():
    data, rem, lim = await _fetch_api_football_json("countries", {})
    items = data.get("response") or []
    for c in items:
        name = (c.get("name") or "").strip()
        if name:
            db.upsert_country(name, c.get("code") or "", c.get("flag") or "")
    return {"count": len(items), "rate_limit_remaining": rem, "rate_limit_limit": lim, "countries": items}


@app.get("/api/v1/providers/api-football/leagues", dependencies=[Depends(require_https), Depends(require_auth)])
async def af_leagues(country: Optional[str] = None, season: Optional[int] = None):
    raw_key = vault.get_decrypted_key()
    rem = lim = None
    if raw_key:
        try:
            data, rem, lim = await _fetch_api_football_json("leagues", {"country": country, "season": season})
            items = data.get("response") or []
        except HTTPException:
            items = public_competitions(season)
    else:
        items = public_competitions(season)
    if country:
        items = [
            item for item in items
            if country.lower() in ((item.get("country") or {}).get("name") or "").lower()
        ]
    for item in items:
        lg = item.get("league") or {}
        ct = item.get("country") or {}
        lid = lg.get("id")
        name = (lg.get("name") or "").strip()
        if lid and name:
            cname = (ct.get("name") or "International").strip()
            seasons = item.get("seasons") or []
            cur_season = next((str(s["year"]) for s in seasons if s.get("current")), str(seasons[-1]["year"]) if seasons else "")
            provider = item.get("_source") or "API-Football v3"
            db.upsert_competition(
                comp_id=f"public-{lid}" if provider == "Public Fixture Sources" else f"af-{lid}",
                provider=provider,
                provider_league_id=str(lid),
                canonical_key=f"{cname.lower()}_{name.lower()}".replace(" ", "_"),
                name=name,
                country=cname,
                league_type=lg.get("type") or "League",
                season=cur_season,
            )
    return {"count": len(items), "rate_limit_remaining": rem, "rate_limit_limit": lim, "leagues": items}


@app.get("/api/v1/providers/api-football/seasons", dependencies=[Depends(require_https), Depends(require_auth)])
async def af_seasons():
    data, rem, lim = await _fetch_api_football_json("leagues/seasons", {})
    return {"seasons": data.get("response") or [], "rate_limit_remaining": rem, "rate_limit_limit": lim}


@app.get("/api/v1/providers/api-football/teams", dependencies=[Depends(require_https), Depends(require_auth)])
async def af_teams(league: str, season: str):
    data, rem, lim = await _fetch_api_football_json("teams", {"league": league, "season": season})
    items = data.get("response") or []
    for item in items:
        t = item.get("team") or {}
        v = item.get("venue") or {}
        if t.get("id") and t.get("name"):
            db.upsert_team(
                team_id=f"af-team-{t['id']}",
                provider="API-Football v3",
                provider_team_id=str(t["id"]),
                name=t["name"],
                code=t.get("code") or "",
                country=t.get("country") or "",
                venue_name=v.get("name") or "",
            )
    return {"count": len(items), "rate_limit_remaining": rem, "rate_limit_limit": lim, "teams": items}


@app.get("/api/v1/providers/api-football/fixtures", dependencies=[Depends(require_https), Depends(require_auth)])
async def af_fixtures(
    league: Optional[str] = None,
    season: Optional[str] = None,
    date: Optional[str] = None,
    from_date: Optional[str] = Query(default=None, alias="from"),
    to_date: Optional[str] = Query(default=None, alias="to"),
    page: int = Query(default=1, ge=1),
    ingest: bool = True,
):
    raw_key = vault.get_decrypted_key()
    public_sources = None
    rem = lim = None
    if raw_key:
        try:
            data, rem, lim = await _fetch_api_football_json(
                "fixtures",
                {"league": league, "season": season, "date": date, "from": from_date, "to": to_date, "page": page},
            )
        except HTTPException as primary_error:
            data = await fetch_public_fixtures(
                league=league, season=season, date_value=date,
                from_date=from_date, to_date=to_date,
            )
            public_sources = data.get("sources")
            if not data.get("response"):
                raise primary_error
    else:
        data = await fetch_public_fixtures(
            league=league, season=season, date_value=date,
            from_date=from_date, to_date=to_date,
        )
        public_sources = data.get("sources")
    items = data.get("response") or []
    report = None
    if ingest and items:
        obs_ts = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
        raw_inputs: list[RawMatchInput] = []
        for item in items:
            fx = item.get("fixture") or {}
            lg = item.get("league") or {}
            tm = item.get("teams") or {}
            gl = item.get("goals") or {}
            sc = item.get("score") or {}
            ht = sc.get("halftime") or {}
            fx_id = fx.get("id")
            if not fx_id:
                continue
            source_name = item.get("_source") or "API-Football v3"
            kickoff = fx.get("date")
            # Date-only schedule data stays visible but is never assigned a fabricated time.
            if not kickoff or "T" not in str(kickoff):
                continue
            raw_inputs.append(
                RawMatchInput(
                    provider=source_name,
                    provider_match_id=str(item.get("_source_id") or fx_id),
                    competition=lg.get("name") or "Unknown",
                    season=str(lg.get("season") or season or ""),
                    home_team=(tm.get("home") or {}).get("name") or "",
                    away_team=(tm.get("away") or {}).get("name") or "",
                    match_status=(fx.get("status") or {}).get("short") or "NS",
                    kickoff_timestamp=kickoff,
                    ft_home=gl.get("home"),
                    ft_away=gl.get("away"),
                    ht_home=ht.get("home"),
                    ht_away=ht.get("away"),
                    source_observation_timestamp=obs_ts,
                    result_availability_timestamp=obs_ts if gl.get("home") is not None else None,
                    data_provenance=source_name,
                )
            )
        # This call is made only after the backend itself fetched the provider
        # response. Public dataset-ingest requests cannot assert trusted chronology.
        # If the only source is date-only, retain it for display without inventing kickoff.
        if raw_inputs:
            rep = ingest_matches(db, raw_inputs, trusted_server_observation=True)
            report = rep.__dict__
    return {"count": len(items), "rate_limit_remaining": rem, "rate_limit_limit": lim, "ingestion_report": report, "fixtures": items, "response": items, "paging": data.get("paging") or {"current": 1, "total": 1}, "errors": data.get("errors") or {}, "sources": public_sources or data.get("sources"), "data_freshness": data.get("data_freshness")}


@app.get("/api/v1/providers/api-football/standings", dependencies=[Depends(require_https), Depends(require_auth)])
async def af_standings(league: str, season: str):
    data, rem, lim = await _fetch_api_football_json("standings", {"league": league, "season": season})
    return {"rate_limit_remaining": rem, "rate_limit_limit": lim, "standings": data.get("response") or []}


@app.get("/api/v1/providers/api-football/statistics", dependencies=[Depends(require_https), Depends(require_auth)])
async def af_statistics(fixture: str):
    data, rem, lim = await _fetch_api_football_json("fixtures/statistics", {"fixture": fixture})
    return {"rate_limit_remaining": rem, "rate_limit_limit": lim, "statistics": data.get("response") or []}


@app.get("/api/v1/providers/api-football/events", dependencies=[Depends(require_https), Depends(require_auth)])
async def af_events(fixture: str):
    data, rem, lim = await _fetch_api_football_json("fixtures/events", {"fixture": fixture})
    return {"rate_limit_remaining": rem, "rate_limit_limit": lim, "events": data.get("response") or []}


@app.get("/api/v1/providers/api-football/lineups", dependencies=[Depends(require_https), Depends(require_auth)])
async def af_lineups(fixture: str):
    data, rem, lim = await _fetch_api_football_json("fixtures/lineups", {"fixture": fixture})
    return {"rate_limit_remaining": rem, "rate_limit_limit": lim, "lineups": data.get("response") or []}


@app.get("/api/v1/providers/api-football/injuries", dependencies=[Depends(require_https), Depends(require_auth)])
async def af_injuries(fixture: Optional[str] = None, league: Optional[str] = None, season: Optional[str] = None):
    data, rem, lim = await _fetch_api_football_json("injuries", {"fixture": fixture, "league": league, "season": season})
    return {"rate_limit_remaining": rem, "rate_limit_limit": lim, "injuries": data.get("response") or []}


@app.get("/api/v1/providers/api-football/odds", dependencies=[Depends(require_https), Depends(require_auth)])
async def af_odds(fixture: str):
    data, rem, lim = await _fetch_api_football_json("odds", {"fixture": fixture})
    return {"rate_limit_remaining": rem, "rate_limit_limit": lim, "odds": data.get("response") or []}


# --- Truth Engine Dataset Ingestion ---
@app.post("/api/v1/datasets/ingest", dependencies=[Depends(require_https), Depends(require_auth)])
def ingest_dataset(req: DatasetIngestRequest):
    if req.matches:
        inputs = [RawMatchInput(**m.model_dump()) for m in req.matches]
        rep = ingest_matches(db, inputs)
        _record_audit_both(
            "dataset_ingest",
            f"{req.source_name} v{req.source_version}: {rep.canonical_validated} validated, {rep.training_eligible} training-eligible, {rep.duplicates_skipped} dup, {rep.rejected} rejected",
            "ok" if rep.rejected == 0 else "warn",
        )
        return {
            "source_name": req.source_name,
            "source_version": req.source_version,
            "accepted_count": rep.canonical_validated,
            "duplicate_count": rep.duplicates_skipped,
            "rejected_count": rep.rejected,
            "truth_engine_report": rep.__dict__,
            "stage_counts": db.get_truth_engine_counts(),
            "timestamp_epoch": int(time.time()),
        }

    # Backwards-compatible SamplePayload path
    seen: set[str] = set()
    accepted: List[dict] = []
    duplicates = 0
    rejected = 0
    raw_inputs: list[RawMatchInput] = []
    obs_ts = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
    for s in req.samples:
        if not s.match_id or s.home_goals < 0 or s.away_goals < 0 or s.kickoff_epoch <= 0:
            rejected += 1
            continue
        if s.match_id in seen:
            duplicates += 1
            continue
        seen.add(s.match_id)
        accepted.append(s.model_dump())
        iso_ts = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(s.kickoff_epoch))
        raw_inputs.append(
            RawMatchInput(
                provider=req.source_name,
                provider_match_id=s.match_id,
                competition=s.league,
                season="unknown",
                home_team=s.home_team,
                away_team=s.away_team,
                match_status="FINISHED",
                kickoff_timestamp=iso_ts,
                ft_home=s.home_goals,
                ft_away=s.away_goals,
                source_observation_timestamp=obs_ts,
                source_version=req.source_version,
                data_provenance=req.source_name,
            )
        )
    if raw_inputs:
        ingest_matches(db, raw_inputs)
    _record_audit_both(
        "dataset_ingest",
        f"{req.source_name} v{req.source_version}: {len(accepted)} accepted, {duplicates} dup, {rejected} rejected",
        "ok",
    )
    return {
        "source_name": req.source_name,
        "source_version": req.source_version,
        "accepted_count": len(accepted),
        "duplicate_count": duplicates,
        "rejected_count": rejected,
        "timestamp_epoch": int(time.time()),
    }


@app.get("/api/v1/datasets/status", dependencies=[Depends(require_https), Depends(require_auth)])
def dataset_status():
    return db.get_truth_engine_counts()


# --- Multi-Market Predictions & Append-Only History Vault ---
@app.post("/api/v1/predictions/generate", dependencies=[Depends(require_https), Depends(require_auth)])
def generate_predictions(req: GeneratePredictionsRequest):
    # Expected-goal overrides are deliberately rejected here. Accepting caller-supplied
    # rates while labelling the result with a trained champion would misrepresent the
    # model provenance; accepting them without a champion would publish an untrained
    # baseline as though it were a production prediction.
    if req.home_xg is not None or req.away_xg is not None:
        raise HTTPException(
            status_code=422,
            detail="Caller-supplied expected goals are not accepted by the production prediction route. Expected goals must come from the active trained champion pipeline.",
        )

    champ = registry.get_champion()
    if champ is None:
        raise HTTPException(
            status_code=424,
            detail="No trained champion model is available. Prediction generation is blocked until a validated champion is promoted.",
        )

    fixture = db.fetch_one(
        "SELECT id, kickoff_timestamp, source_observation_timestamp, match_status, "
        "competition, home_team, away_team FROM canonical_matches WHERE id = ?",
        (req.fixture_id,),
    )
    if fixture is None:
        raise HTTPException(status_code=404, detail="Fixture is not present in the canonical database.")
    generated_at = datetime.now(timezone.utc)
    valid, reason = validate_pre_match_fixture(
        fixture,
        generated_at_utc=generated_at,
        requested_kickoff_timestamp=req.kickoff_timestamp,
        requested_competition=req.competition,
        requested_home_team=req.home_team,
        requested_away_team=req.away_team,
        model_trained_at_epoch=getattr(champ, "trained_at_epoch", None),
    )
    if not valid:
        raise HTTPException(status_code=422, detail=reason)
    model_row = db.fetch_one(
        "SELECT notes FROM model_versions WHERE version_id = ?",
        (champ.version_id,),
    )
    try:
        trusted_provenance = prediction_provenance(
            model_row.get("notes") if model_row else None,
            source="Production Champion",
        )
    except ValueError as exc:
        raise HTTPException(status_code=424, detail=str(exc)) from exc

    try:
        h_xg, a_xg = predict_expected_goals(
            champ, req.competition, req.home_team, req.away_team
        )
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    model_id = champ.model_name
    model_ver = champ.version_id
    rho = champ.rho_dixon_coles

    aux = AuxiliaryStatsInput(**req.aux.model_dump()) if req.aux else None
    preds, skipped = generate_multi_market_predictions(
        fixture_id=req.fixture_id,
        competition=req.competition,
        home_team=req.home_team,
        away_team=req.away_team,
        kickoff_timestamp=req.kickoff_timestamp,
        home_xg=h_xg,
        away_xg=a_xg,
        model_id=model_id,
        model_version=model_ver,
        data_provenance=trusted_provenance,
        rho=rho,
        sample_count=req.sample_count,
        aux=aux,
        odds_home=req.odds_home,
        odds_draw=req.odds_draw,
        odds_away=req.odds_away,
    )
    persisted = persist_predictions_append_only(db, preds) if req.persist else 0
    mc = monte_carlo_1x2(h_xg, a_xg) if req.include_monte_carlo else None
    return {
        "fixture_id": req.fixture_id,
        "home_xg": round(h_xg, 3),
        "away_xg": round(a_xg, 3),
        "model_id": model_id,
        "model_version": model_ver,
        "persisted_count": persisted,
        "predictions": [p.to_dict() for p in preds],
        "skipped_markets": skipped,
        "monte_carlo_summary": mc,
    }


@app.get("/api/v1/predictions", dependencies=[Depends(require_https), Depends(require_auth)])
def list_predictions(
    date: Optional[str] = None,
    competition: Optional[str] = None,
    market: Optional[str] = None,
    model_id: Optional[str] = None,
    settlement_status: Optional[str] = None,
    limit: int = Query(default=100, ge=1, le=500),
):
    clauses: list[str] = []
    params: list[Any] = []
    if date:
        clauses.append("p.kickoff_timestamp LIKE ?")
        params.append(f"{date}%")
    if competition:
        clauses.append("p.competition = ?")
        params.append(competition)
    if market:
        clauses.append("p.market = ?")
        params.append(market)
    if model_id:
        clauses.append("p.model_id = ?")
        params.append(model_id)
    if settlement_status:
        if settlement_status.upper() == "PENDING":
            clauses.append("s.settlement_status IS NULL")
        else:
            clauses.append("s.settlement_status = ?")
            params.append(settlement_status.upper())

    where_sql = f"WHERE {' AND '.join(clauses)}" if clauses else ""
    sql = (
        "SELECT p.*, COALESCE(s.settlement_status, 'PENDING') AS settlement_status, "
        "s.actual_outcome, s.actual_score, s.settled_at, s.payout_roi_unit "
        "FROM predictions_vault p "
        "LEFT JOIN settlements s ON s.prediction_id = p.id "
        f"{where_sql} ORDER BY p.analysis_timestamp DESC LIMIT ?"
    )
    params.append(limit)
    rows = db.fetch_all(sql, tuple(params))
    return {"count": len(rows), "predictions": rows}


@app.post("/api/v1/settlements/run", dependencies=[Depends(require_https), Depends(require_auth)])
def trigger_settlement():
    owner = f"api-{uuid.uuid4().hex[:6]}"
    if not db.acquire_lock("settlement_job", owner, ttl_seconds=120):
        raise HTTPException(status_code=409, detail="Settlement job already running.")
    try:
        summary = run_settlement_pass(db)
        db.record_job("settlement", "COMPLETED", summary=f"settled={summary.settled_count}, pending={summary.pending_count}")
        return summary.__dict__
    finally:
        db.release_lock("settlement_job", owner)


# --- ML Catalog, Training, Walk-Forward Evaluation & Rollback ---
@app.get("/api/v1/models", dependencies=[Depends(require_https), Depends(require_auth)])
def list_models():
    return {"models": registry.list_models()}


@app.get("/api/v1/models/catalog", dependencies=[Depends(require_https), Depends(require_auth)])
def model_catalog():
    # This catalogue describes production-ready families, not merely
    # candidate artifacts that have completed a fitting pass.
    db_trained = db.fetch_all(
        f"SELECT DISTINCT family FROM model_versions WHERE trained_flag = {db.bool_literal(True)} AND status = 'Champion'"
    )
    trained_families = {r["family"] for r in db_trained}
    for model in registry.list_models():
        # The active production artifact uses Poisson goal rates with a
        # Dixon-Coles low-score adjustment. Elo ratings are retained as
        # metadata but are not consumed by the production probability function.
        if model.get("status") == "Champion":
            trained_families.update({"DixonColes", "Poisson"})
    return {
        "catalog": build_model_catalog_status(trained_families),
        "available_engines": detect_optional_ml_engines(),
    }


@app.get("/api/v1/jobs", dependencies=[Depends(require_https), Depends(require_auth)])
def list_jobs():
    return {"jobs": registry.list_jobs(), "db_jobs": db.fetch_all("SELECT * FROM background_jobs ORDER BY started_at_epoch DESC LIMIT 50")}


@app.get("/api/v1/audit", dependencies=[Depends(require_https), Depends(require_auth)])
def list_audit_logs():
    return {"audit": registry.list_audit()}


@app.post("/api/v1/models/train", dependencies=[Depends(require_https), Depends(require_auth)])
def train_model(req: TrainRequest):
    # Training inputs must come only from the canonical database after the
    # Truth Engine has classified their chronology. Caller-supplied samples
    # bypass source provenance and must never be accepted for model training.
    if req.samples:
        raise HTTPException(
            status_code=422,
            detail="Caller-supplied training samples are not accepted. Import records through the Truth Engine and train only from TRAINING_ELIGIBLE canonical rows.",
        )

    training_cutoff_utc = datetime.now(timezone.utc)
    rows = db.fetch_all(
        "SELECT id, kickoff_epoch, kickoff_timestamp, source_observation_timestamp, "
        "result_availability_timestamp, home_team, away_team, ft_home, ft_away, competition "
        "FROM canonical_matches WHERE chronology_status = ? AND kickoff_epoch IS NOT NULL "
        "AND ft_home IS NOT NULL AND ft_away IS NOT NULL ORDER BY kickoff_epoch ASC",
        (CHRONO_TRAINING_ELIGIBLE,),
    )
    # Re-check the stored timestamps at the final training boundary. This
    # deliberately fails closed if a row was manually altered, migrated with
    # incomplete provenance, or otherwise lost its chronology evidence.
    eligible_rows = [
        row for row in rows
        if canonical_row_is_trainable(row, training_cutoff_utc=training_cutoff_utc)
    ]
    samples_list = [
        SamplePayload(
            match_id=r["id"],
            kickoff_epoch=int(r["kickoff_epoch"]),
            home_team=r["home_team"],
            away_team=r["away_team"],
            home_goals=int(r["ft_home"]),
            away_goals=int(r["ft_away"]),
            league=r["competition"],
        )
        for r in eligible_rows
    ]

    if len(samples_list) < 20:
        msg = f"At least 20 chronologically ordered eligible matches are required (found {len(samples_list)})."
        registry.record_job(f"job-{int(time.time() * 1000)}", req.model_name, "Insufficient Data", len(samples_list), None, None, msg)
        db.record_job("model_train", "INSUFFICIENT_DATA", summary=msg)
        raise HTTPException(status_code=400, detail=msg)

    training_lineage = build_training_lineage(
        eligible_rows, training_cutoff_utc=training_cutoff_utc
    )
    samples = [MatchSample(**s.model_dump()) for s in samples_list]
    distinct_kickoffs = len({sample.kickoff_epoch for sample in samples})
    if distinct_kickoffs < 3:
        msg = (
            "At least three distinct kickoff-time groups are required to create "
            "independent training, validation and test partitions."
        )
        registry.record_job(
            f"job-{int(time.time() * 1000)}", req.model_name, "Insufficient Temporal Coverage",
            len(samples), None, None, msg,
        )
        db.record_job("model_train", "INSUFFICIENT_TEMPORAL_COVERAGE", summary=msg)
        raise HTTPException(status_code=400, detail=msg)

    # The registry owns the chronological split and fits rho on its
    # training partition. Do not fit this parameter on the full dataset here.
    wf = walk_forward_evaluate(samples, folds=3)
    artifact = registry.train_and_register(
        samples,
        model_name=req.model_name,
        walk_forward_folds=wf["folds_executed"],
        walk_forward_report=wf,
    )
    tuned_rho = artifact.rho_dixon_coles

    db.execute(
        "INSERT INTO model_versions (version_id, model_name, family, status, trained_flag, train_size, val_size, test_size, brier_score, log_loss, ece, accuracy, roi_pct, trained_at_epoch, notes) "
        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        (
            artifact.version_id,
            artifact.model_name,
            "DixonColes",
            artifact.status,
            db.bool_param(True),
            artifact.train_size,
            artifact.val_size,
            artifact.test_size,
            artifact.test_metrics.brier_score,
            artifact.test_metrics.log_loss,
            artifact.test_metrics.ece,
            artifact.test_metrics.accuracy,
            None,
            artifact.trained_at_epoch,
            encode_training_lineage(
                training_lineage, rho=tuned_rho,
                walk_forward_folds=wf["folds_executed"],
            ),
        ),
    )
    db.execute(
        "INSERT INTO experiment_runs (run_id, model_name, family, dataset_size, walk_forward_folds, brier_score, log_loss, ece, roi_pct, promoted, notes, created_at_epoch) "
        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        (
            f"exp-{artifact.version_id}",
            artifact.model_name,
            "DixonColes",
            len(samples),
            wf["folds_executed"],
            artifact.test_metrics.brier_score,
            artifact.test_metrics.log_loss,
            artifact.test_metrics.ece,
            None,
            db.bool_param(artifact.status == "Champion"),
            encode_training_lineage(
                training_lineage, rho=tuned_rho,
                walk_forward_folds=wf["folds_executed"],
            ),
            artifact.trained_at_epoch,
        ),
    )
    db.record_job(
        "model_train",
        artifact.status.upper(),
        summary=(
            f"Candidate {artifact.version_id}: n={len(samples)}, "
            f"holdout_n={artifact.test_metrics.sample_size}, "
            f"Brier={artifact.test_metrics.brier_score}, "
            f"LogLoss={artifact.test_metrics.log_loss}, "
            f"walk_forward_folds={wf['folds_executed']}, "
            f"walk_forward_brier={wf['mean_brier']}, "
            f"status={artifact.status}; "
            f"{'promoted after passing quality gates' if artifact.status == 'Champion' else 'retained as Challenger; champion promotion gates not met'}"
        ),
        job_id=artifact.version_id,
    )
    return {
        "job_id": artifact.version_id,
        "model_name": artifact.model_name,
        "status": artifact.status,
        "rho_dixon_coles": tuned_rho,
        "brier_score": artifact.test_metrics.brier_score,
        "log_loss": artifact.test_metrics.log_loss,
        "ece": artifact.test_metrics.ece,
        "accuracy": artifact.test_metrics.accuracy,
        "walk_forward": wf,
        "competition_baselines": {
            name: {
                "eligible_training_matches": rates.get("matches", 0),
                "prediction_enabled": rates.get("matches", 0) >= 30,
            }
            for name, rates in artifact.league_goal_rates.items()
        },
        "promotion_gate": {
            "status": artifact.status,
            "walk_forward_folds_required": 3,
            "walk_forward_folds_passed": wf["folds_executed"],
            "uniform_1x2_brier_reference": round(1.0 / 3.0, 4),
            "uniform_1x2_log_loss_reference": round(math.log(3.0), 4),
            "maximum_ece": 0.20,
            "holdout_sample_count": artifact.test_metrics.sample_size,
            "holdout_brier": artifact.test_metrics.brier_score,
            "holdout_log_loss": artifact.test_metrics.log_loss,
            "holdout_ece": artifact.test_metrics.ece,
            "walk_forward_brier": wf["mean_brier"],
            "walk_forward_log_loss": wf["mean_log_loss"],
            "walk_forward_ece": wf["mean_ece"],
        },
        "message": (
            f"Candidate trained on {artifact.train_size} matches and evaluated on "
            f"{artifact.test_metrics.sample_size} supported-competition holdout matches. "
            f"{'It passed the promotion gates and is now Champion.' if artifact.status == 'Champion' else 'It remains a Challenger because the required walk-forward or holdout quality gates were not met.'} "
            f"Production predictions require at least 30 eligible training matches per competition."
        ),
    }


@app.post("/api/v1/models/{version_id}/rollback", dependencies=[Depends(require_https), Depends(require_auth)])
def rollback_model(version_id: str):
    if not registry.rollback_to(version_id):
        raise HTTPException(status_code=404, detail="Model version not found.")
    _record_audit_both("model_rollback", f"Rolled back champion to {version_id}.", "ok", operator="admin")
    return {"rolled_back_to": version_id}


@app.post("/api/v1/predict", dependencies=[Depends(require_https), Depends(require_auth)])
def predict_match(req: PredictRequest):
    champ = registry.get_champion()
    if champ is None:
        raise HTTPException(status_code=404, detail="No trained champion model available.")
    if champ.league_goal_rates and not req.competition:
        raise HTTPException(
            status_code=422,
            detail="Competition is required for competition-specific prediction.",
        )
    try:
        h_xg, a_xg = predict_expected_goals(
            champ, req.competition or "Unknown", req.home_team, req.away_team
        )
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    p_home, p_draw, p_away = predict_1x2_probs(h_xg, a_xg, rho=champ.rho_dixon_coles)
    return {
        "model_version": champ.version_id,
        "home_xg": round(h_xg, 3),
        "away_xg": round(a_xg, 3),
        "p_home": round(p_home, 4),
        "p_draw": round(p_draw, 4),
        "p_away": round(p_away, 4),
    }


@app.post(
    "/api/v1/engine/dixon-coles/multi-market",
    dependencies=[Depends(require_https), Depends(require_auth)],
)
def engine_dixon_coles_multi_market(req: MultiMarketModelRequest):
    """Run the consolidated statistical engine without claiming trained-model status."""
    try:
        result = dixon_coles_probabilities(
            req.home_expected_goals,
            req.away_expected_goals,
            rho=req.rho,
        )
    except (ValueError, ArithmeticError) as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from exc
    return {
        **result,
        "engine_version": "consolidated-dixon-coles-v1",
        "training_status": "statistical_component_not_trained",
        "validation_status": "not_established_by_this_endpoint",
        "data_source": "caller_supplied_expected_goals",
    }


# --- Admin Overview, Autonomous Jobs & Backups ---
@app.get("/api/v1/admin/overview", dependencies=[Depends(require_https), Depends(require_auth)])
def admin_overview():
    counts = db.get_truth_engine_counts()
    payout_rows = db.fetch_all("SELECT payout_roi_unit FROM settlements WHERE payout_roi_unit IS NOT NULL")
    roi_pct = compute_roi_pct([r["payout_roi_unit"] for r in payout_rows])
    last_train = db.fetch_one(
        f"SELECT version_id, model_name, status, brier_score, log_loss, trained_at_epoch FROM model_versions WHERE trained_flag = {db.bool_literal(True)} ORDER BY trained_at_epoch DESC LIMIT 1"
    )
    recent_jobs = db.fetch_all("SELECT * FROM background_jobs ORDER BY started_at_epoch DESC LIMIT 15")
    recent_errors = db.fetch_all("SELECT * FROM audit_logs WHERE status IN ('error', 'warn') ORDER BY timestamp_epoch DESC LIMIT 15")
    db_trained = db.fetch_all(
        f"SELECT DISTINCT family FROM model_versions WHERE trained_flag = {db.bool_literal(True)} AND status = 'Champion'"
    )
    trained_families = {r["family"] for r in db_trained}
    return {
        "backend_version": "2.1.0",
        "backend_status": "healthy",
        "scheduler_enabled": os.environ.get("OMEGA_SCHEDULER_ENABLED", "false").lower() == "true",
        "database": db.health_check(),
        "api_football": vault.get_status().to_public_dict(),
        "counts": counts,
        "roi_pct": roi_pct,
        "last_training": last_train,
        "model_catalog": build_model_catalog_status(trained_families),
        "recent_jobs": recent_jobs,
        "recent_errors": recent_errors,
    }


def _require_scheduler_auth(authorization: Optional[str] = Header(default=None)) -> None:
    sched_token = os.environ.get("OMEGA_SCHEDULER_TOKEN", "").strip()
    admin_token = os.environ.get("OMEGA_BACKEND_TOKEN", "").strip()
    if not sched_token and not admin_token:
        raise HTTPException(status_code=503, detail="Neither OMEGA_SCHEDULER_TOKEN nor OMEGA_BACKEND_TOKEN is configured.")
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Missing bearer token.")
    provided = authorization.removeprefix("Bearer ").strip()
    valid_admin = bool(admin_token) and hmac.compare_digest(provided, admin_token)
    valid_sched = bool(sched_token) and hmac.compare_digest(provided, sched_token)
    if not (valid_admin or valid_sched):
        raise HTTPException(status_code=403, detail="Invalid bearer token.")


async def _execute_admin_job(job_name: str) -> dict[str, Any]:
    allowed = {"settle", "validate", "evaluate_retrain", "provider_health", "sync_fixtures", "generate_predictions"}
    if job_name not in allowed:
        raise HTTPException(status_code=400, detail=f"Unsupported job '{job_name}'. Allowed: {sorted(allowed)}")

    owner = f"job-{uuid.uuid4().hex[:6]}"
    if not db.acquire_lock(f"lock_{job_name}", owner, ttl_seconds=180):
        raise HTTPException(status_code=409, detail=f"Job '{job_name}' is already running.")

    try:
        if job_name == "settle":
            summary = run_settlement_pass(db)
            msg = f"Settled {summary.settled_count} predictions ({summary.pending_count} pending)."
            jid = db.record_job("settle", "COMPLETED", summary=msg)
            return {"job_id": jid, "job_name": job_name, "status": "COMPLETED", "summary": msg, "details": summary.__dict__}

        if job_name == "validate":
            counts = db.get_truth_engine_counts()
            msg = (
                f"Validated Truth Engine: raw={counts['raw_imported_records']}, "
                f"canonical={counts['validated_canonical_records']}, "
                f"training_eligible={counts['chronologically_eligible_training_records']}, "
                f"stat_usable={counts['statistically_usable_records']}, "
                f"imported_only={counts['imported_only_records']}."
            )
            jid = db.record_job("validate", "COMPLETED", summary=msg)
            return {"job_id": jid, "job_name": job_name, "status": "COMPLETED", "summary": msg, "details": counts}

        if job_name == "provider_health":
            raw_key = vault.get_decrypted_key()
            if not raw_key:
                msg = "API-Football credential not configured on backend."
                jid = db.record_job("provider_health", "SKIPPED", summary=msg)
                return {"job_id": jid, "job_name": job_name, "status": "SKIPPED", "summary": msg}
            ok, raw_msg, plan, rem, lim = await _probe_api_football_status(raw_key)
            msg = redact_log_text(raw_msg, [raw_key])
            vault.update_test_telemetry(
                success=ok,
                error_message=None if ok else msg,
                secret_to_redact=raw_key,
                subscription_plan=plan,
                rate_limit_remaining=rem,
                rate_limit_limit=lim,
            )
            jid = db.record_job("provider_health", "COMPLETED" if ok else "WARNING", summary=msg)
            return {"job_id": jid, "job_name": job_name, "status": "COMPLETED" if ok else "WARNING", "summary": msg}

        if job_name == "sync_fixtures":
            raw_key = vault.get_decrypted_key()
            if not raw_key:
                # Use the same public fallback in scheduled sync when no paid key is configured.
                fallback = await af_fixtures(league=None, season=None, date=None, from_date=None, to_date=None, page=1, ingest=True)
                source_counts = {
                    name: details.get("count", 0)
                    for name, details in (fallback.get("sources") or {}).items()
                    if isinstance(details, dict)
                }
                total = fallback.get("count", 0)
                status = "COMPLETED" if total else "WARNING"
                msg = (
                    f"Public fixture sync retrieved {total} fixtures. "
                    f"Source counts: {source_counts}. "
                    "Date-only OpenFootball rows are excluded from canonical timed-match ingestion."
                )
                jid = db.record_job("sync_fixtures", status, summary=msg)
                return {"job_id": jid, "job_name": job_name, "status": status, "summary": msg, "sources": fallback.get("sources")}
            enabled = db.list_enabled_competitions()
            if not enabled:
                msg = "Skipped fixture sync: no competitions are enabled (sync_enabled=TRUE) in database."
                jid = db.record_job("sync_fixtures", "SKIPPED", summary=msg)
                return {"job_id": jid, "job_name": job_name, "status": "SKIPPED", "summary": msg}
            ingested_total = 0
            errors: list[str] = []
            for comp in enabled[:10]:
                params = {"league": str(comp["provider_league_id"]), "season": str(comp.get("season") or "2026")}
                try:
                    payload, _, _ = await _fetch_api_football_json("fixtures", params)
                    raw_items = payload.get("response") or []
                    to_ingest = []
                    for item in raw_items:
                        fx = item.get("fixture") or {}
                        teams = item.get("teams") or {}
                        goals = item.get("goals") or {}
                        score = item.get("score") or {}
                        ht = score.get("halftime") or {}
                        fid = fx.get("id")
                        if not fid:
                            continue
                        to_ingest.append(
                            RawMatchInput(
                                provider="API-Football v3",
                                provider_match_id=str(fid),
                                competition=str(comp.get("name") or "Unknown"),
                                season=str(comp.get("season") or "2026"),
                                home_team=str((teams.get("home") or {}).get("name") or "Home"),
                                away_team=str((teams.get("away") or {}).get("name") or "Away"),
                                match_status=str((fx.get("status") or {}).get("short") or "NS"),
                                kickoff_timestamp=fx.get("date"),
                                ft_home=goals.get("home"),
                                ft_away=goals.get("away"),
                                ht_home=ht.get("home"),
                                ht_away=ht.get("away"),
                                source_observation_timestamp=time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
                            )
                        )
                    if to_ingest:
                        rep = ingest_matches(db, to_ingest)
                        ingested_total += rep.canonical_validated
                except HTTPException as exc:
                    errors.append(f"{comp.get('name')}: HTTP {exc.status_code}")
                except Exception as exc:
                    errors.append(f"{comp.get('name')}: {redact_log_text(str(exc), [raw_key])}")
            status = "COMPLETED" if not errors else ("WARNING" if ingested_total > 0 else "ERROR")
            msg = f"Synced {ingested_total} validated fixtures across {len(enabled[:10])} leagues." + (f" Errors: {'; '.join(errors)}" if errors else "")
            jid = db.record_job("sync_fixtures", status, summary=msg)
            return {"job_id": jid, "job_name": job_name, "status": status, "summary": msg}

        if job_name == "generate_predictions":
            champ = registry.get_champion()
            if champ is None:
                msg = "Skipped prediction generation: no trained Champion model available."
                jid = db.record_job("generate_predictions", "SKIPPED", summary=msg)
                return {"job_id": jid, "job_name": job_name, "status": "SKIPPED", "summary": msg}
            upcoming = db.fetch_all(
                "SELECT * FROM canonical_matches WHERE match_status IN ('NS', 'TBD', 'UPCOMING') ORDER BY kickoff_epoch ASC LIMIT 50"
            )
            if not upcoming:
                msg = "Skipped prediction generation: no upcoming canonical fixtures in database."
                jid = db.record_job("generate_predictions", "SKIPPED", summary=msg)
                return {"job_id": jid, "job_name": job_name, "status": "SKIPPED", "summary": msg}
            persisted_total = 0
            model_row = db.fetch_one(
                "SELECT notes FROM model_versions WHERE version_id = ?",
                (champ.version_id,),
            )
            try:
                trusted_provenance = prediction_provenance(
                    model_row.get("notes") if model_row else None,
                    source="Scheduled Production Champion",
                )
            except ValueError as exc:
                msg = f"Skipped prediction generation: {exc}"
                jid = db.record_job("generate_predictions", "BLOCKED", summary=msg)
                return {"job_id": jid, "job_name": job_name, "status": "BLOCKED", "summary": msg}
            generated_at = datetime.now(timezone.utc)
            for m in upcoming:
                valid, reason = validate_pre_match_fixture(
                    m,
                    generated_at_utc=generated_at,
                    requested_kickoff_timestamp=m.get("kickoff_timestamp"),
                    model_trained_at_epoch=getattr(champ, "trained_at_epoch", None),
                )
                if not valid:
                    logger.info("Skipping fixture %s: %s", m.get("id"), reason)
                    continue
                try:
                    h_xg, a_xg = predict_expected_goals(
                        champ, m["competition"], m["home_team"], m["away_team"]
                    )
                except ValueError as exc:
                    logger.warning(
                        "Skipping fixture %s: %s",
                        m.get("id"),
                        redact_log_text(str(exc)),
                    )
                    continue
                preds, _ = generate_multi_market_predictions(
                    fixture_id=m["id"],
                    competition=m["competition"],
                    home_team=m["home_team"],
                    away_team=m["away_team"],
                    kickoff_timestamp=m.get("kickoff_timestamp"),
                    home_xg=h_xg,
                    away_xg=a_xg,
                    model_id=champ.model_name,
                    model_version=champ.version_id,
                    data_provenance=trusted_provenance,
                    sample_count=champ.train_size,
                    odds_home=m.get("odds_home"),
                    odds_draw=m.get("odds_draw"),
                    odds_away=m.get("odds_away"),
                )
                persisted_total += persist_predictions_append_only(db, preds)
            msg = f"Generated and persisted {persisted_total} new predictions across {len(upcoming)} upcoming fixtures."
            jid = db.record_job("generate_predictions", "COMPLETED", summary=msg)
            return {"job_id": jid, "job_name": job_name, "status": "COMPLETED", "summary": msg}

        # evaluate_retrain
        eligible = int(
            db.scalar("SELECT COUNT(*) FROM canonical_matches WHERE chronology_status = ?", (CHRONO_TRAINING_ELIGIBLE,)) or 0
        )
        if eligible < 30:
            msg = f"Skipped auto-retrain: need >=30 chronologically eligible matches (found {eligible})."
            jid = db.record_job("evaluate_retrain", "INSUFFICIENT_DATA", summary=msg)
            return {"job_id": jid, "job_name": job_name, "status": "INSUFFICIENT_DATA", "summary": msg}
        res = train_model(TrainRequest(model_name="Omega-Auto-Poisson-DixonColes"))
        return {"job_id": res["job_id"], "job_name": job_name, "status": res["status"], "summary": res["message"], "details": res}
    finally:
        db.release_lock(f"lock_{job_name}", owner)


async def _run_scheduled_cycle(source: str = "cloud_scheduler") -> dict[str, Any]:
    results: dict[str, Any] = {}
    for step in ("provider_health", "sync_fixtures", "generate_predictions", "settle", "evaluate_retrain"):
        try:
            results[step] = await _execute_admin_job(step)
        except HTTPException as exc:
            results[step] = {"status": f"HTTP_{exc.status_code}", "summary": str(exc.detail)}
        except Exception as exc:
            results[step] = {"status": "ERROR", "summary": redact_log_text(str(exc))}
    _record_audit_both("scheduler", f"Completed scheduled cycle via {source}.", "ok", operator=source)
    return {"source": source, "results": results}


@app.post("/api/v1/admin/jobs/{job_name}", dependencies=[Depends(require_https), Depends(require_auth)])
async def run_admin_job(job_name: str):
    return await _execute_admin_job(job_name)


@app.post("/api/v1/admin/scheduler/tick", dependencies=[Depends(require_https), Depends(_require_scheduler_auth)])
async def scheduler_tick(job: Optional[str] = Query(default=None)):
    """HTTPS trigger for Google Cloud Scheduler (runs full cycle or a single named job)."""
    if job:
        return await _execute_admin_job(job)
    return await _run_scheduled_cycle(source="cloud_scheduler")


@app.get("/api/v1/admin/backup/snapshot", dependencies=[Depends(require_https), Depends(require_auth)])
def backup_snapshot():
    snap = db.export_backup_snapshot()
    _record_audit_both("backup", "Generated non-secret operational database snapshot.", "ok", operator="admin")
    return snap


# --- Genuine SportyBet Nigeria Non-Staking Share Slip Integration ---
class SportyBetSelectionPayload(BaseModel):
    model_config = ConfigDict(extra="forbid")

    fixture_id: str
    competition: str = ""
    home_team: str
    away_team: str
    kickoff_timestamp: Optional[str] = None
    market_name: str
    selection: str
    local_probability: Optional[float] = None
    local_odds: Optional[float] = None


class SportyBetSlipRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    selections: List[SportyBetSelectionPayload]
    idempotency_key: Optional[str] = None


def _sportybet_error_response(exc: SportyBetError) -> JSONResponse:
    return JSONResponse(
        status_code=exc.http_status,
        content={
            "detail": exc.message,
            "status_code": exc.status_code,
            "waf_blocked": exc.waf_blocked,
            "uncertain_timeout": exc.uncertain_timeout,
            "unavailable_outcomes": exc.unavailable_outcomes,
        },
    )


@app.get("/api/v1/sportybet/status", dependencies=[Depends(require_https), Depends(require_auth)])
async def sportybet_status():
    res = await sportybet_client.check_status()
    return res.to_public_dict()


@app.post("/api/v1/sportybet/validate", dependencies=[Depends(require_https), Depends(require_auth)])
async def sportybet_validate(req: SportyBetSlipRequest):
    inputs = [SportyBetSelectionInput(**item.model_dump()) for item in req.selections]
    try:
        all_valid, validated, combined_odds = await sportybet_client.validate_selections(inputs)
        return {
            "all_valid": all_valid,
            "selections_count": len(validated),
            "combined_odds": combined_odds,
            "results": [v.to_public_dict() for v in validated],
        }
    except SportyBetError as exc:
        _record_audit_both("sportybet_validate", f"Validation failed ({exc.status_code}): {exc.message}", "warn")
        return _sportybet_error_response(exc)


@app.post("/api/v1/sportybet/booking-code", dependencies=[Depends(require_https), Depends(require_auth)])
async def sportybet_create_booking_code(req: SportyBetSlipRequest):
    inputs = [SportyBetSelectionInput(**item.model_dump()) for item in req.selections]
    try:
        result = await sportybet_client.create_booking_code(
            inputs,
            db=db,
            idempotency_key=req.idempotency_key,
        )
        _record_audit_both(
            "sportybet_booking",
            f"Created genuine SportyBet Nigeria booking code {result['share_code']} ({result['selections_count']} selections, odds={result['combined_odds']}).",
            "ok",
            operator="admin",
        )
        return result
    except SportyBetError as exc:
        _record_audit_both(
            "sportybet_booking",
            f"SportyBet booking failed ({exc.status_code}): {exc.message}",
            "warn",
            operator="admin",
        )
        return _sportybet_error_response(exc)


@app.get("/api/v1/sportybet/booking-code/{share_code}", dependencies=[Depends(require_https), Depends(require_auth)])
async def sportybet_read_booking_code(share_code: str):
    try:
        return await sportybet_client.read_booking_code(share_code)
    except SportyBetError as exc:
        return _sportybet_error_response(exc)


@app.get("/api/v1/sportybet/bookings", dependencies=[Depends(require_https), Depends(require_auth)])
def sportybet_list_bookings(limit: int = Query(default=50, ge=1, le=200)):
    return {"bookings": db.list_sportybet_bookings(limit=limit)}
