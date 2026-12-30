"""
Autonomous football ML training, chronological validation, calibration,
and versioned champion/challenger registry for OMEGAPLUS HYBRID.

Uses Python standard library for core Elo, Poisson/Dixon-Coles, chronological
splitting, leakage checks, Brier score, Log Loss, ECE calibration, and model
versioning/rollback. Automatically unlocks Scikit-learn / XGBoost / LightGBM /
CatBoost models when those optional packages are installed in the deployment
environment.
"""

from __future__ import annotations

import json
import math
import os
import time
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Dict, List, Optional, Tuple


@dataclass
class MatchSample:
    match_id: str
    kickoff_epoch: int
    home_team: str
    away_team: str
    home_goals: int
    away_goals: int
    league: str = "Unknown"


@dataclass
class EvaluationReport:
    sample_size: int
    brier_score: float
    log_loss: float
    accuracy: float
    ece: float


@dataclass
class ModelArtifact:
    version_id: str
    model_name: str
    family: str
    trained_at_epoch: int
    train_size: int
    val_size: int
    test_size: int
    home_advantage_elo: float
    rho_dixon_coles: float
    league_avg_home_goals: float
    league_avg_away_goals: float
    # Competition-specific goal environment, fitted only on the training split.
    league_goal_rates: Dict[str, Dict[str, float]]
    team_attack: Dict[str, float]
    team_defense: Dict[str, float]
    team_elo: Dict[str, float]
    test_metrics: EvaluationReport
    status: str  # "Champion", "Challenger", "Archived"
    # Competition-scoped, venue-specific strengths; empty on legacy artifacts.
    team_home_attack: Dict[str, float] = field(default_factory=dict)
    team_away_attack: Dict[str, float] = field(default_factory=dict)
    team_home_defense: Dict[str, float] = field(default_factory=dict)
    team_away_defense: Dict[str, float] = field(default_factory=dict)
    extra_engines_available: List[str] = field(default_factory=list)


def detect_optional_ml_engines() -> List[str]:
    available: List[str] = ["Poisson", "DixonColes", "DynamicElo", "BayesianHierarchical", "MonteCarlo"]
    for pkg, label in [
        ("sklearn", "ScikitLearn"),
        ("xgboost", "XGBoost"),
        ("lightgbm", "LightGBM"),
        ("catboost", "CatBoost"),
    ]:
        try:
            __import__(pkg)
            available.append(label)
        except (ImportError, OSError):
            # Optional native ML packages must never make API health checks fail.
            # Missing shared libraries (for example libgomp) mean unavailable,
            # not a fatal backend startup condition.
            pass
    return available


def build_model_catalog_status(trained_families: Optional[set[str]] = None) -> List[dict]:
    """
    Reports honest runtime availability and training status for all 9 model families.
    Never labels an untrained model as trained.
    """
    trained_families = trained_families or set()
    available = set(detect_optional_ml_engines())
    catalog = [
        ("Poisson", "Poisson", "Trainable (stdlib)"),
        ("Dixon-Coles", "DixonColes", "Trainable (stdlib with rho grid tuning)"),
        ("Dynamic Elo", "DynamicElo", "Trainable (stdlib sequential Elo)"),
        ("XGBoost", "XGBoost", "Requires xgboost package"),
        ("LightGBM", "LightGBM", "Requires lightgbm package"),
        ("CatBoost", "CatBoost", "Requires catboost package"),
        ("Bayesian Hierarchical", "BayesianHierarchical", "Trainable (Empirical Bayes shrinkage)"),
        ("Hidden Markov Model", "HMM", "Enabled only when sequence depth >= 100 matches/league"),
        ("Monte Carlo Simulation", "MonteCarlo", "Available (seeded Poisson score simulation)"),
    ]
    rows: List[dict] = []
    for display_name, key, note in catalog:
        is_avail = key in available
        is_trained = key in trained_families or display_name in trained_families
        rows.append(
            {
                "name": display_name,
                "family": key,
                "engine_available": is_avail,
                "trained": is_trained,
                "status": "Trained" if is_trained else ("Ready (Untrained)" if is_avail else "Unavailable / Untrained"),
                "notes": note,
            }
        )
    return rows


def _team_key(league: str, team: str) -> str:
    return f"{league.strip().casefold()}::{team.strip().casefold()}"


MIN_COMPETITION_MATCHES = 30
LEAGUE_BASELINE_PRIOR_MATCHES = 30.0


def fit_league_goal_baselines(train: List[MatchSample]) -> Dict[str, Dict[str, float]]:
    """Fit competition scoring environments with empirical-Bayes shrinkage."""
    grouped: Dict[str, Dict[str, List[int]]] = {}
    for match in train:
        key = match.league.strip()
        bucket = grouped.setdefault(key, {"home": [], "away": []})
        bucket["home"].append(match.home_goals)
        bucket["away"].append(match.away_goals)
    global_home = max(sum(m.home_goals for m in train) / max(len(train), 1), 0.5)
    global_away = max(sum(m.away_goals for m in train) / max(len(train), 1), 0.5)
    return {
        league: {
            "home": round(
                max((sum(values["home"]) + LEAGUE_BASELINE_PRIOR_MATCHES * global_home) /
                    (len(values["home"]) + LEAGUE_BASELINE_PRIOR_MATCHES), 0.5), 4
            ),
            "away": round(
                max((sum(values["away"]) + LEAGUE_BASELINE_PRIOR_MATCHES * global_away) /
                    (len(values["away"]) + LEAGUE_BASELINE_PRIOR_MATCHES), 0.5), 4
            ),
            "matches": len(values["home"]),
        }
        for league, values in grouped.items()
        if values["home"] and values["away"]
    }


def _rates_for_match(
    match: MatchSample,
    attack: Dict[str, float],
    defense: Dict[str, float],
    league_goal_rates: Dict[str, Dict[str, float]],
    fallback_home: float,
    fallback_away: float,
    team_home_attack: Optional[Dict[str, float]] = None,
    team_away_attack: Optional[Dict[str, float]] = None,
    team_home_defense: Optional[Dict[str, float]] = None,
    team_away_defense: Optional[Dict[str, float]] = None,
) -> Tuple[float, float]:
    league_key = match.league.strip().casefold()
    baseline = next(
        (rates for name, rates in league_goal_rates.items() if name.casefold() == league_key),
        None,
    )
    if baseline is None:
        raise ValueError(f"No training baseline exists for competition: {match.league}")
    home_key = _team_key(match.league, match.home_team)
    away_key = _team_key(match.league, match.away_team)
    home_xg = max(
        0.25,
        baseline["home"]
        * (team_home_attack or {}).get(home_key, attack.get(home_key, 1.0))
        * (team_away_defense or {}).get(away_key, defense.get(away_key, 1.0)),
    )
    away_xg = max(
        0.25,
        baseline["away"]
        * (team_away_attack or {}).get(away_key, attack.get(away_key, 1.0))
        * (team_home_defense or {}).get(home_key, defense.get(home_key, 1.0)),
    )
    return home_xg, away_xg



TEAM_FORM_HALF_LIFE_DAYS = 180.0
TEAM_STRENGTH_PRIOR_MATCHES = 5.0
TEAM_STRENGTH_ITERATIONS = 12


def fit_home_away_team_strengths(
    train: List[MatchSample],
    league_goal_rates: Dict[str, Dict[str, float]],
) -> Tuple[Dict[str, float], Dict[str, float], Dict[str, float], Dict[str, float]]:
    """Fit venue-specific attack/defence strengths using only the supplied history.

    Each observation is exponentially down-weighted with a 180-day half-life.
    Alternating opponent-adjusted updates reduce the bias from facing unusually
    strong or weak opponents. All parameters are isolated by competition.
    """
    if not train:
        return {}, {}, {}, {}
    latest_epoch = max(match.kickoff_epoch for match in train)
    grouped: Dict[str, List[MatchSample]] = {}
    for match in train:
        grouped.setdefault(match.league.strip().casefold(), []).append(match)

    home_attack: Dict[str, float] = {}
    away_attack: Dict[str, float] = {}
    home_defense: Dict[str, float] = {}
    away_defense: Dict[str, float] = {}

    for league_key, matches in grouped.items():
        baseline = next(
            (rates for name, rates in league_goal_rates.items() if name.casefold() == league_key),
            None,
        )
        if baseline is None:
            continue
        home_matches_by_team: Dict[str, List[Tuple[MatchSample, float, str]]] = {}
        away_matches_by_team: Dict[str, List[Tuple[MatchSample, float, str]]] = {}
        for match in matches:
            age_days = max(0.0, (latest_epoch - match.kickoff_epoch) / 86400.0)
            weight = math.exp(-math.log(2.0) * age_days / TEAM_FORM_HALF_LIFE_DAYS)
            home_key = _team_key(match.league, match.home_team)
            away_key = _team_key(match.league, match.away_team)
            home_matches_by_team.setdefault(home_key, []).append((match, weight, away_key))
            away_matches_by_team.setdefault(away_key, []).append((match, weight, home_key))

        home_teams = set(home_matches_by_team)
        away_teams = set(away_matches_by_team)
        ha = {team: 1.0 for team in home_teams}
        aa = {team: 1.0 for team in away_teams}
        hd = {team: 1.0 for team in home_teams}
        ad = {team: 1.0 for team in away_teams}

        def shrunk_ratio(observations: List[Tuple[float, float]]) -> float:
            total_weight = sum(weight for _, weight in observations)
            if total_weight <= 0.0:
                return 1.0
            estimate = (
                sum(value * weight for value, weight in observations)
                + TEAM_STRENGTH_PRIOR_MATCHES
            ) / (total_weight + TEAM_STRENGTH_PRIOR_MATCHES)
            return min(2.5, max(0.35, estimate))

        for _ in range(TEAM_STRENGTH_ITERATIONS):
            for team, team_matches in home_matches_by_team.items():
                obs = [
                    (match.home_goals / max(0.25, baseline["home"] * ad[opponent]), weight)
                    for match, weight, opponent in team_matches
                ]
                ha[team] = shrunk_ratio(obs)
            for team, team_matches in away_matches_by_team.items():
                obs = [
                    (match.home_goals / max(0.25, baseline["home"] * ha[opponent]), weight)
                    for match, weight, opponent in team_matches
                ]
                ad[team] = shrunk_ratio(obs)
            for team, team_matches in away_matches_by_team.items():
                obs = [
                    (match.away_goals / max(0.25, baseline["away"] * hd[opponent]), weight)
                    for match, weight, opponent in team_matches
                ]
                aa[team] = shrunk_ratio(obs)
            for team, team_matches in home_matches_by_team.items():
                obs = [
                    (match.away_goals / max(0.25, baseline["away"] * aa[opponent]), weight)
                    for match, weight, opponent in team_matches
                ]
                hd[team] = shrunk_ratio(obs)

        home_attack.update(ha)
        away_attack.update(aa)
        home_defense.update(hd)
        away_defense.update(ad)

    return home_attack, away_attack, home_defense, away_defense


def fit_dixon_coles_rho(
    train: List[MatchSample],
    attack: Dict[str, float],
    defense: Dict[str, float],
    avg_h: float,
    avg_a: float,
    league_goal_rates: Optional[Dict[str, Dict[str, float]]] = None,
    team_home_attack: Optional[Dict[str, float]] = None,
    team_away_attack: Optional[Dict[str, float]] = None,
    team_home_defense: Optional[Dict[str, float]] = None,
    team_away_defense: Optional[Dict[str, float]] = None,
) -> float:
    """Grid-search rho using three-class 1X2 log loss on the training split."""
    if len(train) < 10:
        return -0.11
    league_goal_rates = league_goal_rates or fit_league_goal_baselines(train)
    best_rho = -0.11
    best_ll = float("inf")
    for step in range(-20, 6):
        rho = round(step * 0.01, 2)
        probability_rows: List[Tuple[float, float, float]] = []
        outcomes: List[int] = []
        for m in train:
            hx, ax = _rates_for_match(
                m, attack, defense, league_goal_rates, avg_h, avg_a,
                team_home_attack, team_away_attack, team_home_defense, team_away_defense,
            )
            probability_rows.append(predict_1x2_probs(hx, ax, rho=rho))
            outcomes.append(0 if m.home_goals > m.away_goals else (1 if m.home_goals == m.away_goals else 2))
        ll = evaluate_multiclass_probabilities(probability_rows, outcomes).log_loss
        if ll < best_ll:
            best_ll = ll
            best_rho = rho
    return best_rho


def walk_forward_evaluate(samples: List[MatchSample], folds: int = 3) -> dict:
    """Expanding-window walk-forward evaluation ensuring zero temporal leakage."""
    groups = _chronological_epoch_groups(samples)
    if len(samples) < 30 or len(groups) < folds + 1 or folds < 2:
        return {"folds_executed": 0, "mean_brier": None, "mean_log_loss": None, "mean_ece": None}
    chunk = len(groups) // (folds + 1)
    briers: List[float] = []
    losses: List[float] = []
    eces: List[float] = []
    for k in range(1, folds + 1):
        tr = [match for group in groups[: k * chunk] for match in group]
        te = [match for group in groups[k * chunk : (k + 1) * chunk] for match in group]
        if not tr or not te:
            continue
        elo, att, dfn, avg_h, avg_a = fit_elo_and_poisson(tr)
        league_rates = fit_league_goal_baselines(tr)
        home_att, away_att, home_def, away_def = fit_home_away_team_strengths(tr, league_rates)
        rho = fit_dixon_coles_rho(
            tr, att, dfn, avg_h, avg_a, league_rates,
            home_att, away_att, home_def, away_def,
        )
        art = ModelArtifact(
            version_id=f"wf-{k}",
            model_name="WalkForward-DC",
            family="DixonColes",
            trained_at_epoch=int(time.time()),
            train_size=len(tr),
            val_size=0,
            test_size=len(te),
            home_advantage_elo=65.0,
            rho_dixon_coles=rho,
            league_avg_home_goals=avg_h,
            league_avg_away_goals=avg_a,
            league_goal_rates=league_rates,
            team_home_attack=home_att,
            team_away_attack=away_att,
            team_home_defense=home_def,
            team_away_defense=away_def,
            team_attack=att,
            team_defense=dfn,
            team_elo=elo,
            test_metrics=EvaluationReport(0, 0.0, 0.0, 0.0, 0.0),
            status="Evaluation",
        )
        rep = evaluate_artifact(art, te)
        # A fold with too little competition-supported holdout evidence is
        # not counted as an executed validation fold.
        if rep.sample_size < MIN_COMPETITION_MATCHES:
            continue
        briers.append(rep.brier_score)
        losses.append(rep.log_loss)
        eces.append(rep.ece)
    if not briers:
        return {"folds_executed": 0, "mean_brier": None, "mean_log_loss": None, "mean_ece": None}
    return {
        "folds_executed": len(briers),
        "mean_brier": round(sum(briers) / len(briers), 4),
        "mean_log_loss": round(sum(losses) / len(losses), 4),
        "mean_ece": round(sum(eces) / len(eces), 4),
    }


def compute_roi_pct(payout_units: List[Optional[float]]) -> Optional[float]:
    valid = [p for p in payout_units if p is not None]
    if not valid:
        return None
    return round((sum(valid) / len(valid)) * 100.0, 2)


def _chronological_epoch_groups(samples: List[MatchSample]) -> List[List[MatchSample]]:
    """Keep matches sharing a kickoff instant in one indivisible time group."""
    ordered = sorted(samples, key=lambda match: (match.kickoff_epoch, match.match_id))
    groups: List[List[MatchSample]] = []
    for match in ordered:
        if not groups or groups[-1][0].kickoff_epoch != match.kickoff_epoch:
            groups.append([match])
        else:
            groups[-1].append(match)
    return groups


def _nearest_group_boundary(
    groups: List[List[MatchSample]], target_count: float, minimum: int, maximum: int
) -> int:
    cumulative = []
    total = 0
    for group in groups:
        total += len(group)
        cumulative.append(total)
    return min(
        range(minimum, maximum + 1),
        key=lambda boundary: abs(cumulative[boundary - 1] - target_count),
    )


def split_chronologically(
    samples: List[MatchSample], train_ratio: float = 0.70, val_ratio: float = 0.15
) -> Tuple[List[MatchSample], List[MatchSample], List[MatchSample]]:
    """Split by kickoff groups so simultaneous fixtures cannot cross partitions."""
    groups = _chronological_epoch_groups(samples)
    if len(groups) < 3:
        return [match for group in groups for match in group], [], []
    train_end = _nearest_group_boundary(groups, len(samples) * train_ratio, 1, len(groups) - 2)
    val_end = _nearest_group_boundary(
        groups, len(samples) * (train_ratio + val_ratio), train_end + 1, len(groups) - 1
    )
    flatten = lambda selected: [match for group in selected for match in group]
    return flatten(groups[:train_end]), flatten(groups[train_end:val_end]), flatten(groups[val_end:])


def has_temporal_leakage(
    train: List[MatchSample], val: List[MatchSample], test: List[MatchSample]
) -> bool:
    if train and val and max(m.kickoff_epoch for m in train) >= min(m.kickoff_epoch for m in val):
        return True
    if val and test and max(m.kickoff_epoch for m in val) >= min(m.kickoff_epoch for m in test):
        return True
    if train and test and max(m.kickoff_epoch for m in train) >= min(m.kickoff_epoch for m in test):
        return True
    return False

def poisson_pmf(k: int, lam: float) -> float:
    if lam <= 0.0:
        return 1.0 if k == 0 else 0.0
    return (lam ** k) * math.exp(-lam) / math.factorial(k)


def dixon_coles_tau(x: int, y: int, lam: float, mu: float, rho: float) -> float:
    if x == 0 and y == 0:
        return 1.0 - (lam * mu * rho)
    if x == 0 and y == 1:
        return 1.0 + (mu * rho)
    if x == 1 and y == 0:
        return 1.0 + (lam * rho)
    if x == 1 and y == 1:
        return 1.0 - rho
    return 1.0


def predict_1x2_probs(
    home_xg: float, away_xg: float, rho: float = -0.11, max_goals: int = 8
) -> Tuple[float, float, float]:
    p_home = 0.0
    p_draw = 0.0
    p_away = 0.0
    total = 0.0
    for h in range(max_goals + 1):
        ph = poisson_pmf(h, home_xg)
        for a in range(max_goals + 1):
            pa = poisson_pmf(a, away_xg)
            prob = max(0.0, ph * pa * dixon_coles_tau(h, a, home_xg, away_xg, rho))
            total += prob
            if h > a:
                p_home += prob
            elif h == a:
                p_draw += prob
            else:
                p_away += prob
    if total <= 0.0:
        return (1 / 3, 1 / 3, 1 / 3)
    return (p_home / total, p_draw / total, p_away / total)


def compute_brier(probs: List[float], outcomes: List[int]) -> float:
    if not probs:
        return 0.0
    return round(sum((p - o) ** 2 for p, o in zip(probs, outcomes)) / len(probs), 4)


def compute_log_loss(probs: List[float], outcomes: List[int]) -> float:
    if not probs:
        return 0.0
    eps = 1e-4
    total = 0.0
    for p, o in zip(probs, outcomes):
        pc = min(max(p, eps), 1.0 - eps)
        total += -math.log(pc) if o == 1 else -math.log(1.0 - pc)
    return round(total / len(probs), 4)


def compute_ece(probs: List[float], outcomes: List[int], bins: int = 5) -> float:
    if not probs:
        return 0.0
    n = len(probs)
    ece = 0.0
    for b in range(bins):
        lo = b / bins
        hi = (b + 1) / bins
        idx = [
            i for i, p in enumerate(probs)
            if (lo <= p <= hi if b == bins - 1 else lo <= p < hi)
        ]
        if idx:
            avg_p = sum(probs[i] for i in idx) / len(idx)
            avg_o = sum(outcomes[i] for i in idx) / len(idx)
            ece += (len(idx) / n) * abs(avg_p - avg_o)
    return round(ece, 4)


def fit_elo_and_poisson(
    train: List[MatchSample], k_factor: float = 24.0, home_adv: float = 65.0
) -> Tuple[Dict[str, float], Dict[str, float], Dict[str, float], float, float]:
    avg_home = sum(m.home_goals for m in train) / max(len(train), 1)
    avg_away = sum(m.away_goals for m in train) / max(len(train), 1)
    avg_home = max(avg_home, 0.5)
    avg_away = max(avg_away, 0.5)

    scored: Dict[str, List[float]] = {}
    conceded: Dict[str, List[float]] = {}
    elo: Dict[str, float] = {}

    for m in sorted(train, key=lambda x: x.kickoff_epoch):
        scored.setdefault(m.home_team, []).append(m.home_goals)
        conceded.setdefault(m.home_team, []).append(m.away_goals)
        scored.setdefault(m.away_team, []).append(m.away_goals)
        conceded.setdefault(m.away_team, []).append(m.home_goals)

        rh = elo.get(m.home_team, 1500.0)
        ra = elo.get(m.away_team, 1500.0)
        exp_h = 1.0 / (1.0 + 10.0 ** ((ra - (rh + home_adv)) / 400.0))
        act_h = 1.0 if m.home_goals > m.away_goals else (0.5 if m.home_goals == m.away_goals else 0.0)
        delta = k_factor * (act_h - exp_h)
        elo[m.home_team] = round(rh + delta, 2)
        elo[m.away_team] = round(ra - delta, 2)

    # Team form is normalized inside its own competition. A club appearing in
    # multiple competitions must not inherit strength from a different league.
    league_means = {
        league.casefold(): (rates["home"] + rates["away"]) / 2.0
        for league, rates in fit_league_goal_baselines(train).items()
    }
    prior_weight = 5.0
    attack_values: Dict[str, List[float]] = {}
    defense_values: Dict[str, List[float]] = {}
    for match in train:
        key_home = _team_key(match.league, match.home_team)
        key_away = _team_key(match.league, match.away_team)
        attack_values.setdefault(key_home, []).append(match.home_goals)
        defense_values.setdefault(key_home, []).append(match.away_goals)
        attack_values.setdefault(key_away, []).append(match.away_goals)
        defense_values.setdefault(key_away, []).append(match.home_goals)
    attack = {
        key: round(
            ((sum(values) + prior_weight * league_means[key.split("::", 1)[0]]) /
             (len(values) + prior_weight)) /
            league_means[key.split("::", 1)[0]],
            4,
        )
        for key, values in attack_values.items()
        if key.split("::", 1)[0] in league_means
    }
    defense = {
        key: round(
            ((sum(values) + prior_weight * league_means[key.split("::", 1)[0]]) /
             (len(values) + prior_weight)) /
            league_means[key.split("::", 1)[0]],
            4,
        )
        for key, values in defense_values.items()
        if key.split("::", 1)[0] in league_means
    }
    return elo, attack, defense, round(avg_home, 4), round(avg_away, 4)


def evaluate_multiclass_probabilities(
    probability_rows: List[Tuple[float, float, float]],
    outcomes: List[int],
) -> EvaluationReport:
    """Score 1X2 predictions as three mutually exclusive outcomes.

    Brier is normalized by two so its range remains [0, 1]. ECE is top-label
    calibration error. Outcome indexes are 0=home, 1=draw, 2=away.
    """
    if len(probability_rows) != len(outcomes):
        raise ValueError("probability_rows and outcomes must have equal lengths")
    if not probability_rows:
        return EvaluationReport(0, 0.0, 0.0, 0.0, 0.0)

    brier_total = 0.0
    loss_total = 0.0
    correct = 0
    calibration_bins: List[List[Tuple[float, float]]] = [[] for _ in range(10)]
    for index, (row, outcome) in enumerate(zip(probability_rows, outcomes)):
        if outcome not in (0, 1, 2):
            raise ValueError(f"outcomes[{index}] must be 0 (home), 1 (draw), or 2 (away)")
        if len(row) != 3 or any(not math.isfinite(float(p)) or float(p) < 0.0 or float(p) > 1.0 for p in row):
            raise ValueError(f"probability_rows[{index}] must contain three finite probabilities in [0, 1]")
        if not math.isclose(sum(row), 1.0, rel_tol=1e-6, abs_tol=1e-6):
            raise ValueError(f"probability_rows[{index}] must sum to one")
        predicted = max(range(3), key=lambda item: row[item])
        confidence = float(row[predicted])
        is_correct = float(predicted == outcome)
        target = [0.0, 0.0, 0.0]
        target[outcome] = 1.0
        brier_total += sum((float(row[i]) - target[i]) ** 2 for i in range(3)) / 2.0
        loss_total += -math.log(max(float(row[outcome]), 1e-12))
        correct += int(is_correct)
        calibration_bins[min(int(confidence * 10), 9)].append((confidence, is_correct))

    ece = 0.0
    total = len(probability_rows)
    for bucket in calibration_bins:
        if bucket:
            mean_confidence = sum(item[0] for item in bucket) / len(bucket)
            mean_accuracy = sum(item[1] for item in bucket) / len(bucket)
            ece += (len(bucket) / total) * abs(mean_confidence - mean_accuracy)

    return EvaluationReport(
        sample_size=total,
        brier_score=round(brier_total / total, 4),
        log_loss=round(loss_total / total, 4),
        accuracy=round((correct / total) * 100.0, 2),
        ece=round(ece, 4),
    )


def evaluate_artifact(artifact: ModelArtifact, samples: List[MatchSample]) -> EvaluationReport:
    if artifact.league_goal_rates:
        samples = [
            match for match in samples
            if any(
                name.casefold() == match.league.strip().casefold()
                and rates.get("matches", 0) >= MIN_COMPETITION_MATCHES
                for name, rates in artifact.league_goal_rates.items()
            )
        ]
    if not samples:
        return EvaluationReport(0, 0.0, 0.0, 0.0, 0.0)
    probability_rows: List[Tuple[float, float, float]] = []
    outcomes: List[int] = []
    for m in samples:
        if artifact.league_goal_rates:
            h_xg, a_xg = _rates_for_match(
                m, artifact.team_attack, artifact.team_defense,
                artifact.league_goal_rates,
                artifact.league_avg_home_goals, artifact.league_avg_away_goals,
                artifact.team_home_attack, artifact.team_away_attack,
                artifact.team_home_defense, artifact.team_away_defense,
            )
        else:
            # Backward compatibility for registry artifacts created before
            # competition-specific baselines were introduced.
            h_att = artifact.team_attack.get(m.home_team, 1.0)
            h_def = artifact.team_defense.get(m.home_team, 1.0)
            a_att = artifact.team_attack.get(m.away_team, 1.0)
            a_def = artifact.team_defense.get(m.away_team, 1.0)
            h_xg = max(0.25, artifact.league_avg_home_goals * h_att * a_def)
            a_xg = max(0.25, artifact.league_avg_away_goals * a_att * h_def)
        probabilities = predict_1x2_probs(h_xg, a_xg, rho=artifact.rho_dixon_coles)
        outcome = 0 if m.home_goals > m.away_goals else (1 if m.home_goals == m.away_goals else 2)
        probability_rows.append(probabilities)
        outcomes.append(outcome)

    return evaluate_multiclass_probabilities(probability_rows, outcomes)



def predict_expected_goals(
    artifact: ModelArtifact,
    competition: str,
    home_team: str,
    away_team: str,
) -> Tuple[float, float]:
    """Return competition-scoped goal rates; reject unsupported competitions."""
    if not artifact.league_goal_rates:
        # Compatibility only for pre-upgrade registry artifacts.
        home_xg = artifact.league_avg_home_goals * artifact.team_attack.get(home_team, 1.0) * artifact.team_defense.get(away_team, 1.0)
        away_xg = artifact.league_avg_away_goals * artifact.team_attack.get(away_team, 1.0) * artifact.team_defense.get(home_team, 1.0)
        return max(0.25, home_xg), max(0.25, away_xg)

    league_key = competition.strip().casefold()
    baseline = next(
        (rates for name, rates in artifact.league_goal_rates.items() if name.casefold() == league_key),
        None,
    )
    if baseline is None:
        raise ValueError(f"No trained goal baseline exists for competition: {competition}")
    if baseline.get("matches", 0) < MIN_COMPETITION_MATCHES:
        raise ValueError(
            f"Competition {competition} has only {baseline.get('matches', 0)} eligible training matches; "
            f"{MIN_COMPETITION_MATCHES} are required."
        )
    home_key = _team_key(competition, home_team)
    away_key = _team_key(competition, away_team)
    home_xg = (
        baseline["home"]
        * artifact.team_home_attack.get(home_key, artifact.team_attack.get(home_key, 1.0))
        * artifact.team_away_defense.get(away_key, artifact.team_defense.get(away_key, 1.0))
    )
    away_xg = (
        baseline["away"]
        * artifact.team_away_attack.get(away_key, artifact.team_attack.get(away_key, 1.0))
        * artifact.team_home_defense.get(home_key, artifact.team_defense.get(home_key, 1.0))
    )
    return max(0.25, home_xg), max(0.25, away_xg)


UNIFORM_1X2_BRIER = 1.0 / 3.0
UNIFORM_1X2_LOG_LOSS = math.log(3.0)
MAX_PROMOTION_ECE = 0.20


def _beats_uniform_1x2_baseline(report: EvaluationReport) -> bool:
    """Require holdout skill beyond the non-informative uniform 1X2 forecast."""
    return (
        report.sample_size >= 100
        and report.brier_score < UNIFORM_1X2_BRIER
        and report.log_loss < UNIFORM_1X2_LOG_LOSS
        and report.ece <= MAX_PROMOTION_ECE
    )


def should_promote(champion: Optional[EvaluationReport], challenger: EvaluationReport, min_samples: int = 100) -> bool:
    """Require unseen holdout skill beyond uniform and, when present, the incumbent."""
    if challenger.sample_size < min_samples or not _beats_uniform_1x2_baseline(challenger):
        return False
    if champion is None or champion.sample_size == 0:
        return True
    if not _beats_uniform_1x2_baseline(champion):
        return True
    return (champion.brier_score - challenger.brier_score) >= 0.005 and challenger.log_loss <= champion.log_loss


class ModelRegistry:
    """Disk-persisted model registry supporting promotion and rollback."""

    def __init__(self, registry_dir: Optional[str] = None):
        self.registry_dir = Path(registry_dir or os.environ.get("OMEGA_REGISTRY_DIR", "./registry_data"))
        self.registry_dir.mkdir(parents=True, exist_ok=True)
        self.index_path = self.registry_dir / "index.json"

    def _load_index(self) -> Dict[str, dict]:
        if not self.index_path.exists():
            return {"champion_id": None, "models": [], "jobs": [], "audit": []}
        data = json.loads(self.index_path.read_text(encoding="utf-8"))
        data.setdefault("models", [])
        data.setdefault("jobs", [])
        data.setdefault("audit", [])
        return data

    def _save_index(self, data: Dict[str, dict]) -> None:
        self.index_path.write_text(json.dumps(data, indent=2), encoding="utf-8")

    def list_models(self) -> List[dict]:
        return self._load_index().get("models", [])

    def list_jobs(self) -> List[dict]:
        return self._load_index().get("jobs", [])

    def list_audit(self) -> List[dict]:
        return self._load_index().get("audit", [])

    def record_job(
        self,
        job_id: str,
        model_name: str,
        status: str,
        sample_count: int,
        brier_score: Optional[float],
        log_loss: Optional[float],
        notes: str = "",
    ) -> None:
        idx = self._load_index()
        idx["jobs"].append(
            {
                "job_id": job_id,
                "model_name": model_name,
                "status": status,
                "sample_count": sample_count,
                "brier_score": brier_score,
                "log_loss": log_loss,
                "notes": notes,
                "timestamp_epoch": int(time.time()),
            }
        )
        self._save_index(idx)

    def record_audit(self, category: str, message: str, status: str = "ok") -> None:
        idx = self._load_index()
        idx["audit"].append(
            {
                "category": category,
                "message": message,
                "status": status,
                "timestamp_epoch": int(time.time()),
            }
        )
        idx["audit"] = idx["audit"][-200:]
        self._save_index(idx)

    def get_champion(self) -> Optional[ModelArtifact]:
        idx = self._load_index()
        champ_id = idx.get("champion_id")
        if not champ_id:
            return None
        path = self.registry_dir / f"{champ_id}.json"
        if not path.exists():
            return None
        raw = json.loads(path.read_text(encoding="utf-8"))
        # Older registry artifacts predate competition-specific goal baselines.
        raw.setdefault("league_goal_rates", {})
        raw.setdefault("team_home_attack", {})
        raw.setdefault("team_away_attack", {})
        raw.setdefault("team_home_defense", {})
        raw.setdefault("team_away_defense", {})
        raw["test_metrics"] = EvaluationReport(**raw["test_metrics"])
        return ModelArtifact(**raw)

    def train_and_register(
        self,
        samples: List[MatchSample],
        model_name: str = "Omega-Poisson-DixonColes",
        rho: float = -0.11,
        walk_forward_folds: int = 0,
        walk_forward_report: Optional[dict] = None,
    ) -> ModelArtifact:
        train, val, test = split_chronologically(samples)
        if not train or not val or not test:
            raise ValueError(
                "Training requires at least three distinct kickoff-time groups so train, validation, and test partitions are independent."
            )
        if has_temporal_leakage(train, val, test):
            raise ValueError("Temporal leakage detected in chronological split.")

        elo, att, dfn, avg_h, avg_a = fit_elo_and_poisson(train)
        league_rates = fit_league_goal_baselines(train)
        home_att, away_att, home_def, away_def = fit_home_away_team_strengths(train, league_rates)
        # rho is a fitted model parameter. It must be estimated from the
        # chronological training partition only, never from validation/test
        # outcomes. Recompute it here instead of trusting a caller-provided
        # value that may have been fitted on the full dataset.
        rho = fit_dixon_coles_rho(
            train, att, dfn, avg_h, avg_a, league_rates,
            home_att, away_att, home_def, away_def,
        )
        version_id = f"m-{int(time.time() * 1000)}"
        draft = ModelArtifact(
            version_id=version_id,
            model_name=model_name,
            family="Poisson-DixonColes",
            trained_at_epoch=int(time.time()),
            train_size=len(train),
            val_size=len(val),
            test_size=len(test),
            home_advantage_elo=65.0,
            rho_dixon_coles=rho,
            league_avg_home_goals=avg_h,
            league_avg_away_goals=avg_a,
            league_goal_rates=league_rates,
            team_home_attack=home_att,
            team_away_attack=away_att,
            team_home_defense=home_def,
            team_away_defense=away_def,
            team_attack=att,
            team_defense=dfn,
            team_elo=elo,
            test_metrics=EvaluationReport(0, 0.0, 0.0, 0.0, 0.0),
            status="Challenger",
            extra_engines_available=detect_optional_ml_engines(),
        )
        draft.test_metrics = evaluate_artifact(draft, test)

        champion = self.get_champion()
        # Compare challenger and incumbent on the exact same current holdout.
        # Comparing stored test scores from different dataset versions/time
        # windows is not an apples-to-apples model-selection test.
        champion_holdout_metrics = (
            evaluate_artifact(champion, test) if champion is not None else None
        )
        # A holdout score alone is insufficient: require all configured
        # expanding-window folds as an independent temporal robustness gate.
        wf_brier = (walk_forward_report or {}).get("mean_brier")
        wf_log_loss = (walk_forward_report or {}).get("mean_log_loss")
        wf_ece = (walk_forward_report or {}).get("mean_ece")
        walk_forward_quality_passed = (
            walk_forward_folds >= 3
            and wf_brier is not None
            and wf_log_loss is not None
            and wf_ece is not None
            and wf_brier < UNIFORM_1X2_BRIER
            and wf_log_loss < UNIFORM_1X2_LOG_LOSS
            and wf_ece <= MAX_PROMOTION_ECE
        )
        promoted = (
            walk_forward_quality_passed
            and should_promote(champion_holdout_metrics, draft.test_metrics)
        )
        draft.status = "Champion" if promoted else "Challenger"

        (self.registry_dir / f"{version_id}.json").write_text(
            json.dumps(asdict(draft), indent=2), encoding="utf-8"
        )

        idx = self._load_index()
        models = idx.get("models", [])
        if promoted:
            for item in models:
                if item.get("status") == "Champion":
                    item["status"] = "Archived"
            idx["champion_id"] = version_id
        models.append(
            {
                "version_id": version_id,
                "model_name": model_name,
                "status": draft.status,
                "trained_at_epoch": draft.trained_at_epoch,
                "test_metrics": asdict(draft.test_metrics),
                "train_size": draft.train_size,
                "test_size": draft.test_size,
            }
        )
        idx["models"] = models
        idx["jobs"].append(
            {
                "job_id": version_id,
                "model_name": model_name,
                "status": draft.status,
                "sample_count": draft.train_size,
                "brier_score": draft.test_metrics.brier_score,
                "log_loss": draft.test_metrics.log_loss,
                "notes": f"Test n={draft.test_size}, ECE={draft.test_metrics.ece}",
                "timestamp_epoch": draft.trained_at_epoch,
            }
        )
        idx["audit"].append(
            {
                "category": "model_train",
                "message": f"{model_name} ({version_id}) -> {draft.status} (Brier={draft.test_metrics.brier_score})",
                "status": "ok",
                "timestamp_epoch": draft.trained_at_epoch,
            }
        )
        self._save_index(idx)
        return draft

    def rollback_to(self, version_id: str) -> bool:
        path = self.registry_dir / f"{version_id}.json"
        if not path.exists():
            return False
        idx = self._load_index()
        found = False
        for item in idx.get("models", []):
            if item["version_id"] == version_id:
                item["status"] = "Champion"
                found = True
            elif item.get("status") == "Champion":
                item["status"] = "Archived"
        if found:
            idx["champion_id"] = version_id
            self._save_index(idx)
        return found
