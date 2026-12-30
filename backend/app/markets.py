"""
Multi-Market Probability Engine for OMEGAPLUS HYBRID.

Strict data gating:
- Goal markets (1X2, Double Chance, DNB, O/U goals, BTTS, Asian/European Handicap)
  use bivariate Poisson with Dixon-Coles low-score adjustment (and optional seeded
  Monte Carlo simulation).
- First-Half Goals require explicit HT expected goals / HT historical evidence.
- Corners, Cards, Shots, and Shots on Target require >= 5 match-level samples of
  that exact statistic — NEVER generated from goal-only statistics!
"""

from __future__ import annotations

import math
import random
import time
from dataclasses import asdict, dataclass
from typing import Optional

from .ml_pipeline import dixon_coles_tau, poisson_pmf


@dataclass
class MarketPredictionRecord:
    fixture_id: str
    competition: str
    home_team: str
    away_team: str
    kickoff_timestamp: Optional[str]
    market: str
    selection: str
    probability: float
    implied_fair_odds: Optional[float]
    bookmaker_odds: Optional[float]
    model_id: str
    model_version: str
    data_provenance: str
    analysis_timestamp: str
    confidence_level: str
    data_limitations: str

    def to_dict(self) -> dict:
        return asdict(self)


@dataclass
class AuxiliaryStatsInput:
    """Optional non-goal historical averages with explicit sample counts."""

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


def _now_iso() -> str:
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())


def _fair_odds(prob: float) -> Optional[float]:
    if prob <= 0.001:
        return None
    return round(1.0 / prob, 3)


def _confidence_label(prob: float, sample_count: int) -> str:
    if sample_count < 10:
        return "Low (Limited History)"
    if prob >= 0.72:
        return "High"
    if prob >= 0.56:
        return "Medium"
    return "Low"


def build_score_matrix(
    home_xg: float, away_xg: float, rho: float = -0.11, max_goals: int = 9
) -> list[list[float]]:
    matrix: list[list[float]] = []
    total = 0.0
    for h in range(max_goals + 1):
        row: list[float] = []
        ph = poisson_pmf(h, max(0.05, home_xg))
        for a in range(max_goals + 1):
            pa = poisson_pmf(a, max(0.05, away_xg))
            p = max(0.0, ph * pa * dixon_coles_tau(h, a, home_xg, away_xg, rho))
            row.append(p)
            total += p
        matrix.append(row)
    if total <= 0.0:
        return matrix
    return [[cell / total for cell in row] for row in matrix]


def poisson_over_prob(lam: float, line: float) -> float:
    """Returns P(X > line) for X ~ Poisson(lam)."""
    k_max = int(math.floor(line))
    cdf = sum(poisson_pmf(k, max(0.01, lam)) for k in range(k_max + 1))
    return min(max(1.0 - cdf, 0.0), 1.0)


def monte_carlo_1x2(
    home_xg: float, away_xg: float, simulations: int = 5000, seed: int = 42
) -> dict[str, float]:
    """Deterministic seeded Monte Carlo simulation of independent Poisson scores."""
    rng = random.Random(seed)

    def sample_poisson(lam: float) -> int:
        L = math.exp(-max(0.01, lam))
        k = 0
        p = 1.0
        while p > L:
            k += 1
            p *= rng.random()
        return k - 1

    hw = dr = aw = o25 = btts = 0
    for _ in range(simulations):
        h = sample_poisson(home_xg)
        a = sample_poisson(away_xg)
        if h > a:
            hw += 1
        elif h == a:
            dr += 1
        else:
            aw += 1
        if h + a > 2:
            o25 += 1
        if h > 0 and a > 0:
            btts += 1
    return {
        "home_win": round(hw / simulations, 4),
        "draw": round(dr / simulations, 4),
        "away_win": round(aw / simulations, 4),
        "over_2_5": round(o25 / simulations, 4),
        "btts_yes": round(btts / simulations, 4),
    }


def generate_multi_market_predictions(
    fixture_id: str,
    competition: str,
    home_team: str,
    away_team: str,
    kickoff_timestamp: Optional[str],
    home_xg: float,
    away_xg: float,
    model_id: str,
    model_version: str,
    data_provenance: str,
    rho: float = -0.11,
    sample_count: int = 0,
    aux: Optional[AuxiliaryStatsInput] = None,
    min_aux_samples: int = 5,
    odds_home: Optional[float] = None,
    odds_draw: Optional[float] = None,
    odds_away: Optional[float] = None,
) -> tuple[list[MarketPredictionRecord], list[str]]:
    """
    Returns (published_predictions, skipped_markets_with_reasons).
    """
    now_ts = _now_iso()
    matrix = build_score_matrix(home_xg, away_xg, rho=rho)
    n = len(matrix)
    records: list[MarketPredictionRecord] = []
    skipped: list[str] = []

    base_lim = "" if sample_count >= 20 else "Limited team sample size; Empirical Bayes shrinkage applied."

    def add(market: str, selection: str, prob: float, lim: str = "", book_odds: Optional[float] = None):
        pc = round(min(max(prob, 0.0001), 0.9999), 4)
        records.append(
            MarketPredictionRecord(
                fixture_id=fixture_id,
                competition=competition,
                home_team=home_team,
                away_team=away_team,
                kickoff_timestamp=kickoff_timestamp,
                market=market,
                selection=selection,
                probability=pc,
                implied_fair_odds=_fair_odds(pc),
                bookmaker_odds=book_odds,
                model_id=model_id,
                model_version=model_version,
                data_provenance=data_provenance,
                analysis_timestamp=now_ts,
                confidence_level=_confidence_label(pc, sample_count),
                data_limitations=lim or base_lim,
            )
        )

    p_home = sum(matrix[h][a] for h in range(n) for a in range(n) if h > a)
    p_draw = sum(matrix[h][a] for h in range(n) for a in range(n) if h == a)
    p_away = sum(matrix[h][a] for h in range(n) for a in range(n) if h < a)

    # 1. 1X2
    add("1X2", "Home Win", p_home, book_odds=odds_home)
    add("1X2", "Draw", p_draw, book_odds=odds_draw)
    add("1X2", "Away Win", p_away, book_odds=odds_away)

    # 2. Double Chance
    add("Double Chance", "1X", p_home + p_draw)
    add("Double Chance", "12", p_home + p_away)
    add("Double Chance", "X2", p_draw + p_away)

    # 3. Draw No Bet (conditional on non-draw)
    non_draw = max(1e-6, p_home + p_away)
    add("Draw No Bet", "Home DNB", p_home / non_draw)
    add("Draw No Bet", "Away DNB", p_away / non_draw)

    # 4. Over/Under Goals (0.5 – 4.5)
    for line in [0.5, 1.5, 2.5, 3.5, 4.5]:
        p_over = sum(matrix[h][a] for h in range(n) for a in range(n) if h + a > line)
        add(f"Over/Under {line} Goals", f"Over {line} Goals", p_over)
        add(f"Over/Under {line} Goals", f"Under {line} Goals", 1.0 - p_over)

    # 5. BTTS
    p_btts = sum(matrix[h][a] for h in range(1, n) for a in range(1, n))
    add("BTTS", "Yes", p_btts)
    add("BTTS", "No", 1.0 - p_btts)

    # 6. Asian Handicap (half-lines + level 0.0)
    for line in [-1.5, -0.5, 0.0, 0.5, 1.5]:
        if line == 0.0:
            add("Asian Handicap", "Home 0.0", p_home / non_draw)
        else:
            p_cov = sum(matrix[h][a] for h in range(n) for a in range(n) if (h - a) + line > 0)
            add("Asian Handicap", f"Home {line:+.1f}", p_cov)

    # 7. European Handicap (-1, +1)
    p_eh_minus1_home = sum(matrix[h][a] for h in range(n) for a in range(n) if (h - a) >= 2)
    p_eh_plus1_away = sum(matrix[h][a] for h in range(n) for a in range(n) if (a - h) >= 0)
    add("European Handicap", "Home -1", p_eh_minus1_home)
    add("European Handicap", "Away +1", p_eh_plus1_away)

    # Strictly gated auxiliary markets
    aux = aux or AuxiliaryStatsInput()

    if aux.ht_home_xg is not None and aux.ht_away_xg is not None and aux.ht_sample_count >= min_aux_samples:
        ht_total = aux.ht_home_xg + aux.ht_away_xg
        add("First-Half Goals", "1H Over 0.5 Goals", poisson_over_prob(ht_total, 0.5), lim=f"HT n={aux.ht_sample_count}")
        add("First-Half Goals", "1H Over 1.5 Goals", poisson_over_prob(ht_total, 1.5), lim=f"HT n={aux.ht_sample_count}")
    else:
        skipped.append(f"First-Half Goals: requires >= {min_aux_samples} HT samples (found {aux.ht_sample_count}).")

    if aux.corners_home_avg is not None and aux.corners_away_avg is not None and aux.corners_sample_count >= min_aux_samples:
        c_lam = aux.corners_home_avg + aux.corners_away_avg
        add("Corners O/U", "Over 8.5 Corners", poisson_over_prob(c_lam, 8.5), lim=f"Corners n={aux.corners_sample_count}")
        add("Corners O/U", "Over 9.5 Corners", poisson_over_prob(c_lam, 9.5), lim=f"Corners n={aux.corners_sample_count}")
    else:
        skipped.append(f"Corners O/U: blocked (requires >= {min_aux_samples} corners samples, never goal-only; found {aux.corners_sample_count}).")

    if aux.cards_home_avg is not None and aux.cards_away_avg is not None and aux.cards_sample_count >= min_aux_samples:
        k_lam = aux.cards_home_avg + aux.cards_away_avg
        add("Cards O/U", "Over 3.5 Cards", poisson_over_prob(k_lam, 3.5), lim=f"Cards n={aux.cards_sample_count}")
    else:
        skipped.append(f"Cards O/U: blocked (requires >= {min_aux_samples} cards samples, never goal-only; found {aux.cards_sample_count}).")

    if aux.shots_home_avg is not None and aux.shots_away_avg is not None and aux.shots_sample_count >= min_aux_samples:
        s_lam = aux.shots_home_avg + aux.shots_away_avg
        add("Shots O/U", "Over 22.5 Shots", poisson_over_prob(s_lam, 22.5), lim=f"Shots n={aux.shots_sample_count}")
    else:
        skipped.append(f"Shots O/U: blocked (requires >= {min_aux_samples} shots samples, never goal-only; found {aux.shots_sample_count}).")

    if aux.sot_home_avg is not None and aux.sot_away_avg is not None and aux.sot_sample_count >= min_aux_samples:
        sot_lam = aux.sot_home_avg + aux.sot_away_avg
        add("Shots on Target O/U", "Over 7.5 SoT", poisson_over_prob(sot_lam, 7.5), lim=f"SoT n={aux.sot_sample_count}")
    else:
        skipped.append(f"Shots on Target O/U: blocked (requires >= {min_aux_samples} SoT samples, never goal-only; found {aux.sot_sample_count}).")

    return records, skipped
