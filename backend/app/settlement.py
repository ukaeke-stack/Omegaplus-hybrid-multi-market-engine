"""
Append-only prediction vault persistence and market-specific settlement engine.
Original predictions in predictions_vault are NEVER overwritten after settlement.
"""

from __future__ import annotations

import re
import time
import uuid
from dataclasses import dataclass
from typing import Optional

from .db import OmegaDatabase
from .markets import MarketPredictionRecord

WON = "WON"
LOST = "LOST"
PUSH = "PUSH"
VOID = "VOID"
PENDING = "PENDING"


def _now_iso() -> str:
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())


def persist_predictions_append_only(db: OmegaDatabase, predictions: list[MarketPredictionRecord]) -> int:
    inserted = 0
    for p in predictions:
        existing = db.fetch_one(
            "SELECT id FROM predictions_vault WHERE fixture_id = ? AND market = ? AND selection = ? AND model_id = ? AND model_version = ?",
            (p.fixture_id, p.market, p.selection, p.model_id, p.model_version),
        )
        if existing is not None:
            continue
        pid = f"pred-{uuid.uuid4().hex[:16]}"
        db.execute(
            "INSERT INTO predictions_vault ("
            "id, fixture_id, competition, home_team, away_team, kickoff_timestamp, "
            "market, selection, probability, implied_fair_odds, bookmaker_odds, "
            "model_id, model_version, data_provenance, analysis_timestamp, "
            "confidence_level, data_limitations, training_eligible"
            ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (
                pid,
                p.fixture_id,
                p.competition,
                p.home_team,
                p.away_team,
                p.kickoff_timestamp,
                p.market,
                p.selection,
                p.probability,
                p.implied_fair_odds,
                p.bookmaker_odds,
                p.model_id,
                p.model_version,
                p.data_provenance,
                p.analysis_timestamp,
                p.confidence_level,
                p.data_limitations,
                db.bool_param(False),
            ),
        )
        inserted += 1
    return inserted


def _extract_line(text: str) -> Optional[float]:
    m = re.search(r"(?:over|under)\s+(\d+(?:\.\d+)?)", text, re.IGNORECASE)
    if m:
        return float(m.group(1))
    m2 = re.search(r"([+-]?\d+(?:\.\d+)?)", text)
    return float(m2.group(1)) if m2 else None


def evaluate_selection(
    market: str,
    selection: str,
    ft_home: int,
    ft_away: int,
    ht_home: Optional[int] = None,
    ht_away: Optional[int] = None,
    corners_total: Optional[int] = None,
    cards_total: Optional[int] = None,
    shots_total: Optional[int] = None,
    sot_total: Optional[int] = None,
) -> tuple[str, str]:
    mkt = market.strip().lower()
    sel = selection.strip().lower()
    total = ft_home + ft_away
    actual_score = f"{ft_home}-{ft_away}"

    if mkt == "1x2":
        if sel in {"home", "home win", "1"}:
            return (WON if ft_home > ft_away else LOST), actual_score
        if sel in {"draw", "x"}:
            return (WON if ft_home == ft_away else LOST), actual_score
        if sel in {"away", "away win", "2"}:
            return (WON if ft_away > ft_home else LOST), actual_score

    if "double chance" in mkt:
        if sel == "1x":
            return (WON if ft_home >= ft_away else LOST), actual_score
        if sel == "12":
            return (WON if ft_home != ft_away else LOST), actual_score
        if sel == "x2":
            return (WON if ft_away >= ft_home else LOST), actual_score

    if "draw no bet" in mkt or mkt == "dnb":
        if ft_home == ft_away:
            return PUSH, actual_score
        if "home" in sel:
            return (WON if ft_home > ft_away else LOST), actual_score
        if "away" in sel:
            return (WON if ft_away > ft_home else LOST), actual_score

    if "btts" in mkt or "both teams" in mkt:
        both = ft_home > 0 and ft_away > 0
        if "yes" in sel:
            return (WON if both else LOST), actual_score
        if "no" in sel:
            return (WON if not both else LOST), actual_score

    if "first-half" in mkt or sel.startswith("1h "):
        if ht_home is None or ht_away is None:
            return PENDING, "HT score unavailable"
        ht_tot = ht_home + ht_away
        line = _extract_line(sel)
        if line is None:
            return VOID, f"HT {ht_home}-{ht_away}"
        if "over" in sel:
            if ht_tot > line:
                return WON, f"HT {ht_home}-{ht_away}"
            if ht_tot == line:
                return PUSH, f"HT {ht_home}-{ht_away}"
            return LOST, f"HT {ht_home}-{ht_away}"
        if "under" in sel:
            if ht_tot < line:
                return WON, f"HT {ht_home}-{ht_away}"
            if ht_tot == line:
                return PUSH, f"HT {ht_home}-{ht_away}"
            return LOST, f"HT {ht_home}-{ht_away}"

    if "corner" in mkt:
        if corners_total is None:
            return PENDING, "Corners unavailable"
        line = _extract_line(sel)
        if line is None:
            return VOID, f"{corners_total} corners"
        if "over" in sel:
            return (WON if corners_total > line else (PUSH if corners_total == line else LOST)), f"{corners_total} corners"
        if "under" in sel:
            return (WON if corners_total < line else (PUSH if corners_total == line else LOST)), f"{corners_total} corners"

    if "card" in mkt:
        if cards_total is None:
            return PENDING, "Cards unavailable"
        line = _extract_line(sel)
        if line is None:
            return VOID, f"{cards_total} cards"
        if "over" in sel:
            return (WON if cards_total > line else (PUSH if cards_total == line else LOST)), f"{cards_total} cards"

    if "shots on target" in mkt or "sot" in mkt:
        if sot_total is None:
            return PENDING, "SoT unavailable"
        line = _extract_line(sel)
        if line is None:
            return VOID, f"{sot_total} SoT"
        if "over" in sel:
            return (WON if sot_total > line else (PUSH if sot_total == line else LOST)), f"{sot_total} SoT"

    if "shot" in mkt:
        if shots_total is None:
            return PENDING, "Shots unavailable"
        line = _extract_line(sel)
        if line is None:
            return VOID, f"{shots_total} shots"
        if "over" in sel:
            return (WON if shots_total > line else (PUSH if shots_total == line else LOST)), f"{shots_total} shots"

    if "over/under" in mkt or "total" in mkt:
        line = _extract_line(sel)
        if line is None:
            return VOID, actual_score
        if "over" in sel:
            return (WON if total > line else (PUSH if total == line else LOST)), f"{total} goals"
        if "under" in sel:
            return (WON if total < line else (PUSH if total == line else LOST)), f"{total} goals"

    if "asian handicap" in mkt:
        line = _extract_line(sel)
        if line is None:
            return VOID, actual_score
        adj = (ft_home - ft_away) + line if "home" in sel else (ft_away - ft_home) + line
        if adj > 0:
            return WON, actual_score
        if adj == 0:
            return PUSH, actual_score
        return LOST, actual_score

    if "european handicap" in mkt:
        line = _extract_line(sel)
        if line is None:
            return VOID, actual_score
        adj = (ft_home - ft_away) + line if "home" in sel else (ft_away - ft_home) + line
        return (WON if adj > 0 else LOST), actual_score

    return VOID, actual_score


@dataclass
class SettlementSummary:
    settled_count: int = 0
    won_count: int = 0
    lost_count: int = 0
    push_count: int = 0
    void_count: int = 0
    pending_count: int = 0


def run_settlement_pass(db: OmegaDatabase) -> SettlementSummary:
    summary = SettlementSummary()
    pending_rows = db.fetch_all(
        "SELECT p.id, p.fixture_id, p.market, p.selection, p.bookmaker_odds "
        "FROM predictions_vault p "
        "LEFT JOIN settlements s ON s.prediction_id = p.id "
        "WHERE s.prediction_id IS NULL"
    )
    now_ts = _now_iso()

    for row in pending_rows:
        match = db.fetch_one(
            "SELECT match_status, ft_home, ft_away, ht_home, ht_away, "
            "corners_home, corners_away, cards_home, cards_away, "
            "shots_home, shots_away, shots_on_target_home, shots_on_target_away, provider "
            "FROM canonical_matches WHERE id = ? OR provider_match_id = ?",
            (row["fixture_id"], row["fixture_id"]),
        )
        if not match or match["ft_home"] is None or match["ft_away"] is None:
            summary.pending_count += 1
            continue
        if match["match_status"] not in {"FT", "AET", "PEN", "FINISHED"}:
            summary.pending_count += 1
            continue

        corners_tot = (match["corners_home"] + match["corners_away"]) if match["corners_home"] is not None and match["corners_away"] is not None else None
        cards_tot = (match["cards_home"] + match["cards_away"]) if match["cards_home"] is not None and match["cards_away"] is not None else None
        shots_tot = (match["shots_home"] + match["shots_away"]) if match["shots_home"] is not None and match["shots_away"] is not None else None
        sot_tot = (match["shots_on_target_home"] + match["shots_on_target_away"]) if match["shots_on_target_home"] is not None and match["shots_on_target_away"] is not None else None

        status, outcome = evaluate_selection(
            market=row["market"],
            selection=row["selection"],
            ft_home=match["ft_home"],
            ft_away=match["ft_away"],
            ht_home=match["ht_home"],
            ht_away=match["ht_away"],
            corners_total=corners_tot,
            cards_total=cards_tot,
            shots_total=shots_tot,
            sot_total=sot_tot,
        )
        if status == PENDING:
            summary.pending_count += 1
            continue

        odds = row.get("bookmaker_odds")
        roi_unit: Optional[float] = None
        if odds and odds > 1.0:
            if status == WON:
                roi_unit = round(odds - 1.0, 4)
            elif status == LOST:
                roi_unit = -1.0
            elif status in {PUSH, VOID}:
                roi_unit = 0.0

        db.execute(
            "INSERT INTO settlements (prediction_id, fixture_id, settlement_status, actual_outcome, actual_score, settled_at, settlement_source, payout_roi_unit) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            (
                row["id"],
                row["fixture_id"],
                status,
                outcome,
                f"{match['ft_home']}-{match['ft_away']}",
                now_ts,
                match["provider"],
                roi_unit,
            ),
        )
        summary.settled_count += 1
        if status == WON:
            summary.won_count += 1
        elif status == LOST:
            summary.lost_count += 1
        elif status == PUSH:
            summary.push_count += 1
        elif status == VOID:
            summary.void_count += 1

    db.record_audit(
        "settlement_engine",
        f"Settlement pass: {summary.settled_count} settled (W:{summary.won_count} L:{summary.lost_count} P:{summary.push_count} V:{summary.void_count}), {summary.pending_count} pending.",
        "ok",
    )
    return summary
