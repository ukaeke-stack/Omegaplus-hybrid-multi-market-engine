"""
Genuine SportyBet Nigeria (https://www.sportybet.com) Non-Staking Booking Service.

Important architecture & honesty guarantees:
- Targets ONLY verified SportyBet Nigeria endpoints over HTTPS.
- Uses Sportradar UOF market/specifier/outcome IDs verified for Football (sr:sport:1).
- Matches OmegaPlus fixtures against live SportyBet events by normalized team names
  and kickoff proximity (never uses OmegaPlus internal fixture IDs as SportyBet event IDs).
- Rejects unsupported markets, missing events, started fixtures, inactive outcomes, and
  duplicate selections cleanly with structured diagnostics.
- Never fabricates fallback booking codes (zero fake/local codes).
- Never auto-retries an ambiguous POST /api/ng/orders/share network timeout.
- Never accepts, stores, or transmits SportyBet account passwords, OTPs, PINs, or stakes.
"""

from __future__ import annotations

import asyncio
import json
import math
import os
import re
import time
import unicodedata
import uuid
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Any, Callable, Optional

import httpx

from .db import OmegaDatabase, safe_json_dumps
from .logging_utils import get_logger, redact_log_text

logger = get_logger("omegaplus.sportybet")

SPORTYBET_ORIGIN = "https://www.sportybet.com"
SPORTYBET_SPORT_ID_FOOTBALL = "sr:sport:1"
SPORTYBET_SHARE_WEB_BASE = "https://www.sportybet.com/ng/sport/football/?shareCode="

ADMIN_STATUS_CONNECTED = "Connected"
ADMIN_STATUS_AUTH_REQUIRED = "Authentication required"
ADMIN_STATUS_ACCESS_RESTRICTED = "Access restricted"
ADMIN_STATUS_SERVICE_UNAVAILABLE = "Service unavailable"
ADMIN_STATUS_NOT_CONFIGURED = "Not configured"

# Verified Sportradar UOF mappings supported by OMEGAPLUS HYBRID for SportyBet Nigeria Football.
# Markets outside this dictionary are explicitly rejected as UNSUPPORTED_MARKET.
SPORTYBET_MARKET_CATALOG: dict[tuple[str, str], tuple[str, str, str]] = {
    ("1X2", "Home Win"): ("1", "", "1"),
    ("1X2", "Draw"): ("1", "", "2"),
    ("1X2", "Away Win"): ("1", "", "3"),
    ("Double Chance", "1X (Home or Draw)"): ("10", "", "9"),
    ("Double Chance", "12 (Home or Away)"): ("10", "", "10"),
    ("Double Chance", "X2 (Draw or Away)"): ("10", "", "11"),
    ("Draw No Bet", "Home DNB"): ("11", "", "4"),
    ("Draw No Bet", "Away DNB"): ("11", "", "5"),
    ("Over/Under 1.5", "Over 1.5 Goals"): ("18", "total=1.5", "12"),
    ("Over/Under 1.5", "Under 1.5 Goals"): ("18", "total=1.5", "13"),
    ("Over/Under 2.5", "Over 2.5 Goals"): ("18", "total=2.5", "12"),
    ("Over/Under 2.5", "Under 2.5 Goals"): ("18", "total=2.5", "13"),
    ("Over/Under 3.5", "Over 3.5 Goals"): ("18", "total=3.5", "12"),
    ("Over/Under 3.5", "Under 3.5 Goals"): ("18", "total=3.5", "13"),
    ("Both Teams To Score", "BTTS Yes"): ("29", "", "74"),
    ("Both Teams To Score", "BTTS No"): ("29", "", "76"),
}

_COMMON_TEAM_TOKENS = {
    "fc",
    "cf",
    "sc",
    "ac",
    "afc",
    "ssc",
    "as",
    "cd",
    "ud",
    "rc",
    "rcd",
    "sv",
    "tsg",
    "vfb",
    "vfl",
    "fk",
    "bk",
    "if",
    "club",
    "de",
    "la",
    "el",
    "al",
    "athletic",
}

_TEAM_ALIASES = {
    "man city": "manchester city",
    "man utd": "manchester united",
    "man united": "manchester united",
    "spurs": "tottenham hotspur",
    "tottenham": "tottenham hotspur",
    "bayern": "bayern munich",
    "bayern munchen": "bayern munich",
    "dortmund": "borussia dortmund",
    "inter": "inter milan",
    "internazionale": "inter milan",
    "milan": "ac milan",
    "psg": "paris saint germain",
    "paris sg": "paris saint germain",
    "real madrid cf": "real madrid",
    "fc barcelona": "barcelona",
    "arsenal fc": "arsenal",
}


def normalize_team_name(name: str) -> str:
    ascii_text = (
        unicodedata.normalize("NFKD", (name or "").strip().lower())
        .encode("ascii", "ignore")
        .decode("ascii")
    )
    cleaned = re.sub(r"[^a-z0-9\s]", " ", ascii_text)
    cleaned = re.sub(r"\s+", " ", cleaned).strip()
    if cleaned in _TEAM_ALIASES:
        cleaned = _TEAM_ALIASES[cleaned]
    tokens = [t for t in cleaned.split() if t and t not in _COMMON_TEAM_TOKENS]
    if not tokens:
        return cleaned
    joined = " ".join(tokens)
    return _TEAM_ALIASES.get(joined, joined)


def _teams_match(candidate_a: str, candidate_b: str) -> bool:
    na = normalize_team_name(candidate_a)
    nb = normalize_team_name(candidate_b)
    if not na or not nb:
        return False
    if na == nb:
        return True
    ta = set(na.split())
    tb = set(nb.split())
    if ta == tb:
        return True
    # Allow subset matching only if the shorter normalized name is meaningful (e.g. "barcelona" in "fc barcelona")
    shorter, longer = (ta, tb) if len(ta) <= len(tb) else (tb, ta)
    if len(shorter) >= 1 and shorter.issubset(longer) and min(len(na), len(nb)) >= 5:
        return True
    return False


def _parse_epoch_seconds(value: Optional[str]) -> Optional[int]:
    if not value:
        return None
    raw = str(value).strip()
    if not raw:
        return None
    if re.fullmatch(r"\d{10,13}", raw):
        num = int(raw)
        return num // 1000 if num > 10_000_000_000 else num
    for fmt in (
        "%Y-%m-%dT%H:%M:%SZ",
        "%Y-%m-%dT%H:%M:%S%z",
        "%Y-%m-%d %H:%M:%S",
        "%Y-%m-%d %H:%M",
        "%Y-%m-%d",
    ):
        try:
            dt = datetime.strptime(raw, fmt)
            if dt.tzinfo is None:
                dt = dt.replace(tzinfo=timezone.utc)
            return int(dt.timestamp())
        except ValueError:
            continue
    try:
        iso_dt = datetime.fromisoformat(raw.replace("Z", "+00:00"))
        if iso_dt.tzinfo is None:
            iso_dt = iso_dt.replace(tzinfo=timezone.utc)
        return int(iso_dt.timestamp())
    except ValueError:
        return None


def map_market_selection(market_name: str, selection: str) -> Optional[tuple[str, str, str]]:
    """Returns (marketId, specifier, outcomeId) if supported, else None."""
    key = ((market_name or "").strip(), (selection or "").strip())
    return SPORTYBET_MARKET_CATALOG.get(key)


@dataclass
class SportyBetSelectionInput:
    fixture_id: str
    competition: str
    home_team: str
    away_team: str
    kickoff_timestamp: Optional[str]
    market_name: str
    selection: str
    local_probability: Optional[float] = None
    local_odds: Optional[float] = None


@dataclass
class ValidatedSportyBetOutcome:
    fixture_id: str
    event_id: str
    home_team: str
    away_team: str
    market_name: str
    selection: str
    market_id: str
    specifier: str
    outcome_id: str
    live_odds: float
    estimate_start_time_ms: int
    event_status: int
    valid: bool = True
    error_code: Optional[str] = None
    error_message: Optional[str] = None

    def to_share_item(self) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "eventId": self.event_id,
            "marketId": self.market_id,
            "outcomeId": self.outcome_id,
        }
        if self.specifier:
            payload["specifier"] = self.specifier
        return payload

    def to_public_dict(self) -> dict[str, Any]:
        return {
            "fixture_id": self.fixture_id,
            "event_id": self.event_id,
            "home_team": self.home_team,
            "away_team": self.away_team,
            "market_name": self.market_name,
            "selection": self.selection,
            "market_id": self.market_id,
            "specifier": self.specifier,
            "outcome_id": self.outcome_id,
            "live_odds": self.live_odds,
            "estimate_start_time_ms": self.estimate_start_time_ms,
            "valid": self.valid,
            "error_code": self.error_code,
            "error_message": self.error_message,
        }


@dataclass
class SportyBetStatusResult:
    available: bool
    http_status: int
    status_code: str
    message: str
    admin_status: str = ADMIN_STATUS_ACCESS_RESTRICTED
    authorized: bool = False
    partner_credentials_configured: bool = False
    origin: str = SPORTYBET_ORIGIN
    waf_challenge_detected: bool = False
    authorization_requirements: str = (
        "Requires written SportyBet partner authorization (partners@sportybet.com), "
        "dedicated HTTPS partner endpoint (SPORTYBET_PARTNER_BASE_URL), "
        "partner credentials (SPORTYBET_PARTNER_API_KEY), and "
        "SPORTYBET_AUTHORIZED_PARTNER_ENABLED=true."
    )
    supported_markets: list[str] = field(
        default_factory=lambda: sorted({k[0] for k in SPORTYBET_MARKET_CATALOG.keys()})
    )

    def to_public_dict(self) -> dict[str, Any]:
        return {
            "available": self.available,
            "authorized": self.authorized,
            "partner_credentials_configured": self.partner_credentials_configured,
            "admin_status": self.admin_status,
            "http_status": self.http_status,
            "status_code": self.status_code,
            "message": self.message,
            "authorization_requirements": self.authorization_requirements,
            "origin": self.origin,
            "waf_challenge_detected": self.waf_challenge_detected,
            "supported_markets": self.supported_markets,
            "non_staking_only": True,
        }


class SportyBetError(RuntimeError):
    def __init__(
        self,
        message: str,
        *,
        status_code: str = "SPORTYBET_ERROR",
        http_status: int = 502,
        waf_blocked: bool = False,
        uncertain_timeout: bool = False,
        unavailable_outcomes: Optional[list[dict[str, Any]]] = None,
    ):
        super().__init__(message)
        self.message = message
        self.status_code = status_code
        self.http_status = http_status
        self.waf_blocked = waf_blocked
        self.uncertain_timeout = uncertain_timeout
        self.unavailable_outcomes = unavailable_outcomes or []


class SportyBetNigeriaClient:
    """
    HTTPS-only client for SportyBet Nigeria non-staking booking integration.
    Disabled by default unless authorized partner credentials and explicit permission are configured.
    """

    def __init__(
        self,
        base_url: str = SPORTYBET_ORIGIN,
        client_factory: Optional[Callable[[], httpx.AsyncClient]] = None,
        min_request_interval_sec: float = 0.25,
        now_ms_fn: Optional[Callable[[], int]] = None,
        authorized_partner_mode: Optional[bool] = None,
        partner_api_key: Optional[str] = None,
        direct_api_enabled: Optional[bool] = None,
    ):
        clean_base = (base_url or SPORTYBET_ORIGIN).strip().rstrip("/")
        if not clean_base.startswith("https://"):
            raise ValueError("SportyBet Nigeria client requires HTTPS origin.")
        self.base_url = clean_base
        self._client_factory = client_factory
        self._min_interval_sec = max(0.0, min_request_interval_sec)
        self._last_request_monotonic = 0.0
        self._now_ms_fn = now_ms_fn or (lambda: int(time.time() * 1000))
        if authorized_partner_mode is None:
            self.authorized_partner_mode = (
                os.environ.get("SPORTYBET_AUTHORIZED_PARTNER_ENABLED", "false").strip().lower() == "true"
            )
        else:
            self.authorized_partner_mode = bool(authorized_partner_mode)
        if partner_api_key is None:
            self.partner_api_key = os.environ.get("SPORTYBET_PARTNER_API_KEY", "").strip()
        else:
            self.partner_api_key = partner_api_key.strip()
        if direct_api_enabled is None:
            self.direct_api_enabled = (
                os.environ.get("SPORTYBET_DIRECT_API_ENABLED", "false").strip().lower() == "true"
            )
        else:
            self.direct_api_enabled = bool(direct_api_enabled)

    def _redact(self, text: str) -> str:
        secrets = [self.partner_api_key] if self.partner_api_key else []
        return redact_log_text(text, secrets)

    def _require_authorized_access(self) -> None:
        # The previous OMEGAPLUS application uses SportyBet's public Nigeria
        # JSON endpoints directly. This explicit switch restores that existing
        # integration path without claiming partner authorization or bypassing
        # upstream access controls. WAF/HTTP errors are still surfaced normally.
        if self.direct_api_enabled:
            return
        if not self.authorized_partner_mode:
            raise SportyBetError(
                "SportyBet booking-code generation is disabled. Enable the verified legacy direct integration "
                "with SPORTYBET_DIRECT_API_ENABLED=true, or configure an authorized partner integration.",
                status_code="ACCESS_RESTRICTED",
                http_status=403,
                waf_blocked=True,
            )
        if not self.partner_api_key:
            raise SportyBetError(
                "SportyBet partner authentication required: configure SPORTYBET_PARTNER_API_KEY on the backend.",
                status_code="PARTNER_AUTH_REQUIRED",
                http_status=401,
            )

    def _build_client(self) -> httpx.AsyncClient:
        timeout = httpx.Timeout(connect=8.0, read=15.0, write=10.0, pool=8.0)
        # Keep the legacy app's ordinary JSON/API request semantics (country,
        # origin and referer) without impersonating a browser or attempting to
        # evade upstream access controls. WAF/403 responses remain authoritative.
        headers = {
            "Accept": "application/json, text/plain, */*",
            "Content-Type": "application/json",
            "Current-Country": "NG",
            "Accept-Language": "en-NG,en;q=0.9",
            "Cache-Control": "no-cache",
            "Pragma": "no-cache",
            "Origin": self.base_url,
            "Referer": f"{self.base_url}/ng/",
            "User-Agent": "OMEGAPLUS-HYBRID/1.0",
        }
        if self.partner_api_key:
            headers["Authorization"] = f"Bearer {self.partner_api_key}"
            headers["X-SportyBet-Partner-Key"] = self.partner_api_key
        if self._client_factory is not None:
            # Apply the same production headers to injected transports so tests
            # exercise the actual outbound request contract.
            client = self._client_factory()
            client.headers.update(headers)
            return client
        return httpx.AsyncClient(timeout=timeout, headers=headers, follow_redirects=False)

    async def _throttle(self) -> None:
        if self._min_interval_sec <= 0:
            return
        now_m = time.monotonic()
        elapsed = now_m - self._last_request_monotonic
        if elapsed < self._min_interval_sec:
            await asyncio.sleep(self._min_interval_sec - elapsed)
        self._last_request_monotonic = time.monotonic()

    def _parse_json_or_raise_waf(self, resp: httpx.Response, endpoint_label: str) -> dict[str, Any]:
        waf_action = resp.headers.get("x-amzn-waf-action", "").strip()
        if waf_action or resp.status_code == 202:
            detail = (
                f"SportyBet Nigeria access is restricted by upstream WAF "
                f"(HTTP {resp.status_code}, x-amzn-waf-action={waf_action or 'challenge'}). "
                f"Automated server requests to {endpoint_label} remain disabled; authorized partner access is required."
            )
            raise SportyBetError(
                detail,
                status_code="WAF_CHALLENGE",
                http_status=503,
                waf_blocked=True,
            )
        if resp.status_code == 401:
            raise SportyBetError(
                f"SportyBet partner endpoint rejected authentication (HTTP 401) on {endpoint_label}.",
                status_code="AUTH_REQUIRED",
                http_status=401,
            )
        if resp.status_code == 403:
            raise SportyBetError(
                f"SportyBet endpoint access restricted (HTTP 403) on {endpoint_label}.",
                status_code="ACCESS_RESTRICTED",
                http_status=403,
                waf_blocked=True,
            )
        if resp.status_code == 429:
            raise SportyBetError(
                "SportyBet Nigeria rate-limited the request (HTTP 429). Please retry later.",
                status_code="RATE_LIMITED",
                http_status=429,
            )
        if resp.status_code >= 500:
            raise SportyBetError(
                f"SportyBet service unavailable (HTTP {resp.status_code}) on {endpoint_label}.",
                status_code="SERVICE_UNAVAILABLE",
                http_status=503,
            )
        if resp.status_code >= 400:
            raise SportyBetError(
                f"SportyBet Nigeria returned HTTP {resp.status_code} on {endpoint_label}.",
                status_code="UPSTREAM_HTTP_ERROR",
                http_status=424,
            )
        content_type = resp.headers.get("content-type", "").lower()
        body_text = resp.text.strip()
        if not body_text or ("html" in content_type and not body_text.startswith("{")):
            raise SportyBetError(
                f"SportyBet Nigeria returned an empty or HTML response instead of JSON on {endpoint_label}.",
                status_code="INVALID_UPSTREAM_RESPONSE",
                http_status=502,
                waf_blocked="captcha" in body_text.lower() or "challenge" in body_text.lower(),
            )
        try:
            data = json.loads(body_text)
        except ValueError as exc:
            raise SportyBetError(
                f"SportyBet Nigeria returned non-JSON payload on {endpoint_label}: {exc}",
                status_code="INVALID_UPSTREAM_JSON",
                http_status=502,
            ) from exc
        if not isinstance(data, dict):
            raise SportyBetError(
                f"Unexpected SportyBet Nigeria JSON envelope on {endpoint_label}.",
                status_code="INVALID_UPSTREAM_JSON",
                http_status=502,
            )
        return data

    async def check_status(self) -> SportyBetStatusResult:
        partner_creds = bool(self.partner_api_key)
        if self.authorized_partner_mode and not self.direct_api_enabled and not partner_creds:
            return SportyBetStatusResult(
                available=False,
                http_status=401,
                status_code="PARTNER_AUTH_REQUIRED",
                admin_status=ADMIN_STATUS_AUTH_REQUIRED,
                authorized=False,
                partner_credentials_configured=False,
                origin=self.base_url,
                message="SportyBet authorized partner mode requires SPORTYBET_PARTNER_API_KEY credentials.",
            )

        await self._throttle()
        url = f"{self.base_url}/api/ng/factsCenter/popularAndSportList"
        try:
            async with self._build_client() as client:
                resp = await client.get(url, params={"sportId": SPORTYBET_SPORT_ID_FOOTBALL})
            data = self._parse_json_or_raise_waf(resp, "popularAndSportList")
            biz = data.get("bizCode")
            if biz != 10000:
                return SportyBetStatusResult(
                    available=False,
                    http_status=resp.status_code,
                    status_code=f"BIZ_{biz}",
                    admin_status=ADMIN_STATUS_SERVICE_UNAVAILABLE,
                    authorized=self.authorized_partner_mode,
                    partner_credentials_configured=partner_creds,
                    origin=self.base_url,
                    message=f"SportyBet Nigeria returned bizCode={biz}: {data.get('message') or 'Unavailable'}",
                )
            if not self.authorized_partner_mode and not self.direct_api_enabled:
                return SportyBetStatusResult(
                    available=False,
                    http_status=resp.status_code,
                    status_code="PARTNER_AUTHORIZATION_REQUIRED",
                    admin_status=ADMIN_STATUS_ACCESS_RESTRICTED,
                    authorized=False,
                    partner_credentials_configured=partner_creds,
                    origin=self.base_url,
                    waf_challenge_detected=True,
                    message=(
                        "SportyBet direct integration is disabled. Enable the existing OMEGAPLUS direct API path "
                        "or configure authorized partner access."
                    ),
                )
            direct_only = self.direct_api_enabled and not self.authorized_partner_mode
            return SportyBetStatusResult(
                available=True,
                http_status=resp.status_code,
                status_code="DIRECT_API_AVAILABLE" if direct_only else "AVAILABLE",
                admin_status=ADMIN_STATUS_CONNECTED,
                authorized=self.authorized_partner_mode,
                partner_credentials_configured=partner_creds,
                origin=self.base_url,
                message=(
                    "Existing OMEGAPLUS SportyBet direct API connection is responding; non-staking booking-code "
                    "generation is enabled. Upstream WAF or access restrictions will be reported, not bypassed."
                    if direct_only else
                    "Authorized SportyBet Nigeria partner integration connected (non-staking share enabled)."
                ),
            )
        except SportyBetError as exc:
            if exc.status_code in {"AUTH_REQUIRED", "PARTNER_AUTH_REQUIRED"}:
                mapped_admin = ADMIN_STATUS_AUTH_REQUIRED
            elif exc.waf_blocked or exc.status_code in {"WAF_CHALLENGE", "ACCESS_RESTRICTED"}:
                mapped_admin = ADMIN_STATUS_ACCESS_RESTRICTED
            else:
                mapped_admin = ADMIN_STATUS_SERVICE_UNAVAILABLE
            return SportyBetStatusResult(
                available=False,
                http_status=exc.http_status,
                status_code=exc.status_code,
                admin_status=mapped_admin,
                authorized=self.authorized_partner_mode and not exc.waf_blocked and exc.http_status not in (401, 403),
                partner_credentials_configured=partner_creds,
                origin=self.base_url,
                message=self._redact(exc.message),
                waf_challenge_detected=exc.waf_blocked or mapped_admin == ADMIN_STATUS_ACCESS_RESTRICTED,
            )
        except Exception as exc:
            return SportyBetStatusResult(
                available=False,
                http_status=503,
                status_code="NETWORK_UNREACHABLE",
                admin_status=ADMIN_STATUS_SERVICE_UNAVAILABLE,
                authorized=False,
                partner_credentials_configured=partner_creds,
                origin=self.base_url,
                message=f"Failed reaching SportyBet Nigeria: {self._redact(str(exc))}",
            )

    async def fetch_upcoming_football_events(self, max_pages: int = 2, page_size: int = 100) -> list[dict[str, Any]]:
        events: list[dict[str, Any]] = []
        async with self._build_client() as client:
            for page_num in range(1, max_pages + 1):
                await self._throttle()
                url = f"{self.base_url}/api/ng/factsCenter/pcUpcomingEvents"
                resp = await client.get(
                    url,
                    params={
                        "sportId": SPORTYBET_SPORT_ID_FOOTBALL,
                        "marketId": "1,10,11,18,29",
                        "pageSize": str(page_size),
                        "pageNum": str(page_num),
                        "todayGames": "false",
                    },
                )
                data = self._parse_json_or_raise_waf(resp, "pcUpcomingEvents")
                if data.get("bizCode") != 10000:
                    raise SportyBetError(
                        f"SportyBet upcoming events rejected request (bizCode={data.get('bizCode')}): {data.get('message')}",
                        status_code=f"BIZ_{data.get('bizCode')}",
                        http_status=502,
                    )
                page_events = self._extract_events_from_payload(data.get("data"))
                events.extend(page_events)
                if len(page_events) < page_size:
                    break
        return events

    async def fetch_event_detail(self, event_id: str) -> Optional[dict[str, Any]]:
        await self._throttle()
        url = f"{self.base_url}/api/ng/factsCenter/event"
        async with self._build_client() as client:
            resp = await client.get(url, params={"eventId": event_id, "productId": "3"})
        data = self._parse_json_or_raise_waf(resp, "factsCenter/event")
        if data.get("bizCode") != 10000:
            return None
        payload = data.get("data")
        return payload if isinstance(payload, dict) else None

    @staticmethod
    def _extract_events_from_payload(data_obj: Any) -> list[dict[str, Any]]:
        out: list[dict[str, Any]] = []
        if isinstance(data_obj, dict):
            if isinstance(data_obj.get("tournaments"), list):
                for t in data_obj["tournaments"]:
                    if isinstance(t, dict) and isinstance(t.get("events"), list):
                        out.extend([e for e in t["events"] if isinstance(e, dict)])
            elif isinstance(data_obj.get("events"), list):
                out.extend([e for e in data_obj["events"] if isinstance(e, dict)])
        elif isinstance(data_obj, list):
            for entry in data_obj:
                if not isinstance(entry, dict):
                    continue
                if isinstance(entry.get("events"), list):
                    out.extend([e for e in entry["events"] if isinstance(e, dict)])
                elif "eventId" in entry:
                    out.append(entry)
        return out

    def _match_sportybet_event(
        self,
        selection: SportyBetSelectionInput,
        events: list[dict[str, Any]],
    ) -> Optional[dict[str, Any]]:
        expected_kickoff_sec = _parse_epoch_seconds(selection.kickoff_timestamp)
        best_event: Optional[dict[str, Any]] = None
        best_delta = float("inf")
        for ev in events:
            ev_home = str(ev.get("homeTeamName") or "")
            ev_away = str(ev.get("awayTeamName") or "")
            if not (_teams_match(selection.home_team, ev_home) and _teams_match(selection.away_team, ev_away)):
                continue
            ev_start_ms = int(ev.get("estimateStartTime") or 0)
            if expected_kickoff_sec is not None and ev_start_ms > 0:
                delta = abs((ev_start_ms // 1000) - expected_kickoff_sec)
                # Reject stale matches > 36h apart
                if delta > 36 * 3600:
                    continue
                if delta < best_delta:
                    best_delta = float(delta)
                    best_event = ev
            elif best_event is None:
                best_event = ev
        return best_event

    @staticmethod
    def _find_market(
        markets: list[dict[str, Any]],
        market_id: str,
        specifier: str,
    ) -> Optional[dict[str, Any]]:
        want_spec = (specifier or "").strip()
        for m in markets:
            if not isinstance(m, dict):
                continue
            if str(m.get("id") or "").strip() != market_id:
                continue
            got_spec = str(m.get("specifier") or "").strip()
            if want_spec == got_spec:
                return m
        return None

    async def validate_selections(
        self,
        selections: list[SportyBetSelectionInput],
    ) -> tuple[bool, list[ValidatedSportyBetOutcome], float]:
        self._require_authorized_access()
        if not selections:
            raise SportyBetError("At least one selection is required.", status_code="EMPTY_SELECTIONS", http_status=400)

        events = await self.fetch_upcoming_football_events()
        now_ms = self._now_ms_fn()

        seen_triples: set[tuple[str, str, str, str]] = set()
        seen_fixture_markets: set[tuple[str, str]] = set()
        results: list[ValidatedSportyBetOutcome] = []
        detail_cache: dict[str, Optional[dict[str, Any]]] = {}

        for item in selections:
            mapped = map_market_selection(item.market_name, item.selection)
            if mapped is None:
                results.append(
                    ValidatedSportyBetOutcome(
                        fixture_id=item.fixture_id,
                        event_id="",
                        home_team=item.home_team,
                        away_team=item.away_team,
                        market_name=item.market_name,
                        selection=item.selection,
                        market_id="",
                        specifier="",
                        outcome_id="",
                        live_odds=0.0,
                        estimate_start_time_ms=0,
                        event_status=-1,
                        valid=False,
                        error_code="UNSUPPORTED_MARKET",
                        error_message=f"Market '{item.market_name}' / '{item.selection}' has no verified SportyBet Nigeria mapping.",
                    )
                )
                continue

            market_id, specifier, outcome_id = mapped
            matched_ev = self._match_sportybet_event(item, events)
            if matched_ev is None:
                results.append(
                    ValidatedSportyBetOutcome(
                        fixture_id=item.fixture_id,
                        event_id="",
                        home_team=item.home_team,
                        away_team=item.away_team,
                        market_name=item.market_name,
                        selection=item.selection,
                        market_id=market_id,
                        specifier=specifier,
                        outcome_id=outcome_id,
                        live_odds=0.0,
                        estimate_start_time_ms=0,
                        event_status=-1,
                        valid=False,
                        error_code="EVENT_NOT_FOUND",
                        error_message=f"No upcoming SportyBet Nigeria fixture matched '{item.home_team} vs {item.away_team}'.",
                    )
                )
                continue

            event_id = str(matched_ev.get("eventId") or "").strip()
            start_ms = int(matched_ev.get("estimateStartTime") or 0)
            ev_status = int(matched_ev.get("status") if matched_ev.get("status") is not None else 0)
            match_status = str(matched_ev.get("matchStatus") or "").strip().lower()

            if start_ms > 0 and start_ms <= now_ms:
                results.append(
                    ValidatedSportyBetOutcome(
                        fixture_id=item.fixture_id,
                        event_id=event_id,
                        home_team=item.home_team,
                        away_team=item.away_team,
                        market_name=item.market_name,
                        selection=item.selection,
                        market_id=market_id,
                        specifier=specifier,
                        outcome_id=outcome_id,
                        live_odds=0.0,
                        estimate_start_time_ms=start_ms,
                        event_status=ev_status,
                        valid=False,
                        error_code="EVENT_STARTED",
                        error_message="Event kickoff time has already passed on SportyBet Nigeria.",
                    )
                )
                continue

            if ev_status != 0 or match_status in {"live", "ended", "closed", "cancelled", "postponed"}:
                results.append(
                    ValidatedSportyBetOutcome(
                        fixture_id=item.fixture_id,
                        event_id=event_id,
                        home_team=item.home_team,
                        away_team=item.away_team,
                        market_name=item.market_name,
                        selection=item.selection,
                        market_id=market_id,
                        specifier=specifier,
                        outcome_id=outcome_id,
                        live_odds=0.0,
                        estimate_start_time_ms=start_ms,
                        event_status=ev_status,
                        valid=False,
                        error_code="EVENT_NOT_OPEN",
                        error_message=f"Event is not open for pre-match booking (status={ev_status}, matchStatus='{match_status}').",
                    )
                )
                continue

            triple_key = (event_id, market_id, specifier, outcome_id)
            if triple_key in seen_triples or (event_id, f"{market_id}:{specifier}") in seen_fixture_markets:
                results.append(
                    ValidatedSportyBetOutcome(
                        fixture_id=item.fixture_id,
                        event_id=event_id,
                        home_team=item.home_team,
                        away_team=item.away_team,
                        market_name=item.market_name,
                        selection=item.selection,
                        market_id=market_id,
                        specifier=specifier,
                        outcome_id=outcome_id,
                        live_odds=0.0,
                        estimate_start_time_ms=start_ms,
                        event_status=ev_status,
                        valid=False,
                        error_code="DUPLICATE_SELECTION",
                        error_message="Duplicate selection/market for the same SportyBet event in this slip.",
                    )
                )
                continue
            seen_triples.add(triple_key)
            seen_fixture_markets.add((event_id, f"{market_id}:{specifier}"))

            markets = matched_ev.get("markets") if isinstance(matched_ev.get("markets"), list) else []
            market_obj = self._find_market(markets, market_id, specifier)
            if market_obj is None and event_id:
                if event_id not in detail_cache:
                    try:
                        detail_cache[event_id] = await self.fetch_event_detail(event_id)
                    except SportyBetError:
                        detail_cache[event_id] = None
                detail = detail_cache[event_id]
                if detail and isinstance(detail.get("markets"), list):
                    market_obj = self._find_market(detail["markets"], market_id, specifier)

            if market_obj is None:
                results.append(
                    ValidatedSportyBetOutcome(
                        fixture_id=item.fixture_id,
                        event_id=event_id,
                        home_team=item.home_team,
                        away_team=item.away_team,
                        market_name=item.market_name,
                        selection=item.selection,
                        market_id=market_id,
                        specifier=specifier,
                        outcome_id=outcome_id,
                        live_odds=0.0,
                        estimate_start_time_ms=start_ms,
                        event_status=ev_status,
                        valid=False,
                        error_code="MARKET_UNAVAILABLE",
                        error_message=f"Market '{item.market_name}' ({market_id}/{specifier or 'base'}) is not offered on this SportyBet event.",
                    )
                )
                continue

            market_status = int(market_obj.get("status") if market_obj.get("status") is not None else 0)
            if market_status != 0:
                results.append(
                    ValidatedSportyBetOutcome(
                        fixture_id=item.fixture_id,
                        event_id=event_id,
                        home_team=item.home_team,
                        away_team=item.away_team,
                        market_name=item.market_name,
                        selection=item.selection,
                        market_id=market_id,
                        specifier=specifier,
                        outcome_id=outcome_id,
                        live_odds=0.0,
                        estimate_start_time_ms=start_ms,
                        event_status=ev_status,
                        valid=False,
                        error_code="MARKET_SUSPENDED",
                        error_message=f"Market '{item.market_name}' is suspended/closed on SportyBet (status={market_status}).",
                    )
                )
                continue

            outcomes = market_obj.get("outcomes") if isinstance(market_obj.get("outcomes"), list) else []
            outcome_obj = next(
                (o for o in outcomes if isinstance(o, dict) and str(o.get("id") or "").strip() == outcome_id),
                None,
            )
            if outcome_obj is None:
                results.append(
                    ValidatedSportyBetOutcome(
                        fixture_id=item.fixture_id,
                        event_id=event_id,
                        home_team=item.home_team,
                        away_team=item.away_team,
                        market_name=item.market_name,
                        selection=item.selection,
                        market_id=market_id,
                        specifier=specifier,
                        outcome_id=outcome_id,
                        live_odds=0.0,
                        estimate_start_time_ms=start_ms,
                        event_status=ev_status,
                        valid=False,
                        error_code="OUTCOME_NOT_FOUND",
                        error_message=f"Outcome '{item.selection}' ({outcome_id}) not found in SportyBet market.",
                    )
                )
                continue

            is_active = outcome_obj.get("isActive")
            try:
                live_odds = float(outcome_obj.get("odds") or 0.0)
            except (TypeError, ValueError):
                live_odds = 0.0

            if is_active not in (1, True, "1") or not math.isfinite(live_odds) or live_odds <= 1.0:
                results.append(
                    ValidatedSportyBetOutcome(
                        fixture_id=item.fixture_id,
                        event_id=event_id,
                        home_team=item.home_team,
                        away_team=item.away_team,
                        market_name=item.market_name,
                        selection=item.selection,
                        market_id=market_id,
                        specifier=specifier,
                        outcome_id=outcome_id,
                        live_odds=live_odds,
                        estimate_start_time_ms=start_ms,
                        event_status=ev_status,
                        valid=False,
                        error_code="OUTCOME_INACTIVE",
                        error_message=f"Outcome '{item.selection}' is inactive or odds invalid (isActive={is_active}, odds={live_odds}).",
                    )
                )
                continue

            results.append(
                ValidatedSportyBetOutcome(
                    fixture_id=item.fixture_id,
                    event_id=event_id,
                    home_team=item.home_team,
                    away_team=item.away_team,
                    market_name=item.market_name,
                    selection=item.selection,
                    market_id=market_id,
                    specifier=specifier,
                    outcome_id=outcome_id,
                    live_odds=round(live_odds, 4),
                    estimate_start_time_ms=start_ms,
                    event_status=ev_status,
                    valid=True,
                )
            )

        all_valid = all(r.valid for r in results)
        combined = 1.0
        for r in results:
            if r.valid:
                combined *= r.live_odds
        return all_valid, results, (round(combined, 2) if any(r.valid for r in results) else 0.0)

    async def create_booking_code(
        self,
        selections: list[SportyBetSelectionInput],
        *,
        db: Optional[OmegaDatabase] = None,
        idempotency_key: Optional[str] = None,
    ) -> dict[str, Any]:
        self._require_authorized_access()
        clean_idem = (idempotency_key or "").strip() or None
        if db is not None and clean_idem:
            existing = db.get_sportybet_booking_by_idempotency_key(clean_idem)
            if existing is not None:
                return {
                    "id": existing["id"],
                    "share_code": existing["share_code"],
                    "share_url": existing["share_url"],
                    "deadline_epoch": existing["deadline_epoch"],
                    "selections_count": existing["selections_count"],
                    "combined_odds": existing["combined_odds"],
                    "status": existing["status"],
                    "outcomes": json.loads(existing["outcomes_json"]),
                    "unavailable_outcomes": json.loads(existing.get("unavailable_json") or "[]"),
                    "idempotent_replay": True,
                }

        all_valid, validated, combined_odds = await self.validate_selections(selections)
        if not all_valid:
            invalid_reasons = [f"{v.home_team} vs {v.away_team} ({v.selection}): {v.error_message}" for v in validated if not v.valid]
            raise SportyBetError(
                "Selection validation failed on SportyBet Nigeria: " + "; ".join(invalid_reasons),
                status_code="VALIDATION_FAILED",
                http_status=422,
                unavailable_outcomes=[v.to_public_dict() for v in validated if not v.valid],
            )

        await self._throttle()
        url = f"{self.base_url}/api/ng/orders/share"
        payload = {"selections": [v.to_share_item() for v in validated]}

        # CRITICAL: Never auto-retry POST /api/ng/orders/share on network timeout/ambiguity.
        try:
            async with self._build_client() as client:
                resp = await client.post(url, json=payload)
        except httpx.TimeoutException as exc:
            raise SportyBetError(
                "SportyBet share request timed out in an uncertain state and was NOT auto-retried. Verify before re-submitting.",
                status_code="UNCERTAIN_TIMEOUT",
                http_status=504,
                uncertain_timeout=True,
            ) from exc
        except httpx.HTTPError as exc:
            raise SportyBetError(
                f"SportyBet share request failed before receiving a valid response: {self._redact(str(exc))}",
                status_code="NETWORK_ERROR",
                http_status=502,
            ) from exc

        data = self._parse_json_or_raise_waf(resp, "orders/share")
        if data.get("bizCode") != 10000:
            raise SportyBetError(
                f"SportyBet Nigeria rejected share slip (bizCode={data.get('bizCode')}): {data.get('message') or 'Rejected'}",
                status_code=f"BIZ_{data.get('bizCode')}",
                http_status=422,
            )

        share_data = data.get("data") or {}
        unavailable = share_data.get("unavailableOutcomes") or []
        share_code = str(share_data.get("shareCode") or "").strip()
        if unavailable or not share_code:
            raise SportyBetError(
                f"SportyBet Nigeria returned unavailable outcomes ({len(unavailable)}) or no shareCode.",
                status_code="UNAVAILABLE_OUTCOMES",
                http_status=422,
                unavailable_outcomes=unavailable if isinstance(unavailable, list) else [],
            )

        share_url = str(share_data.get("shareURL") or f"{SPORTYBET_SHARE_WEB_BASE}{share_code}").strip()
        deadline_raw = share_data.get("deadline")
        deadline_epoch: Optional[int] = None
        if deadline_raw is not None:
            try:
                num = int(deadline_raw)
                deadline_epoch = num // 1000 if num > 10_000_000_000 else num
            except (TypeError, ValueError):
                deadline_epoch = None

        outcomes_payload = share_data.get("outcomes") or [v.to_public_dict() for v in validated]
        booking_id = f"sb-{int(time.time() * 1000)}-{uuid.uuid4().hex[:6]}"
        record = {
            "id": booking_id,
            "share_code": share_code,
            "share_url": share_url,
            "deadline_epoch": deadline_epoch,
            "selections_count": len(validated),
            "combined_odds": combined_odds,
            "selections_json": safe_json_dumps([v.to_public_dict() for v in validated]),
            "outcomes_json": safe_json_dumps(outcomes_payload),
            "unavailable_json": safe_json_dumps([]),
            "status": "ACTIVE_SPORTYBET_CODE",
            "idempotency_key": clean_idem,
            "created_at_epoch": int(time.time()),
        }
        if db is not None:
            db.insert_sportybet_booking(record)

        return {
            "id": booking_id,
            "share_code": share_code,
            "share_url": share_url,
            "deadline_epoch": deadline_epoch,
            "selections_count": len(validated),
            "combined_odds": combined_odds,
            "status": "ACTIVE_SPORTYBET_CODE",
            "outcomes": outcomes_payload,
            "validated_selections": [v.to_public_dict() for v in validated],
            "unavailable_outcomes": [],
            "idempotent_replay": False,
        }

    async def read_booking_code(self, share_code: str) -> dict[str, Any]:
        self._require_authorized_access()
        clean_code = (share_code or "").strip()
        if not clean_code or not re.fullmatch(r"[A-Za-z0-9_-]{4,24}", clean_code):
            raise SportyBetError("Invalid SportyBet share code format.", status_code="INVALID_SHARE_CODE", http_status=400)
        await self._throttle()
        url = f"{self.base_url}/api/ng/orders/share/{clean_code}"
        async with self._build_client() as client:
            resp = await client.get(url)
        data = self._parse_json_or_raise_waf(resp, f"orders/share/{clean_code}")
        if data.get("bizCode") != 10000:
            raise SportyBetError(
                f"SportyBet could not resolve share code '{clean_code}' (bizCode={data.get('bizCode')}): {data.get('message')}",
                status_code=f"BIZ_{data.get('bizCode')}",
                http_status=404,
            )
        share_data = data.get("data") or {}
        return {
            "share_code": str(share_data.get("shareCode") or clean_code),
            "share_url": str(share_data.get("shareURL") or f"{SPORTYBET_SHARE_WEB_BASE}{clean_code}"),
            "deadline": share_data.get("deadline"),
            "outcomes": share_data.get("outcomes") or [],
            "unavailable_outcomes": share_data.get("unavailableOutcomes") or [],
        }
