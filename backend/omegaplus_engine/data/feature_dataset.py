"""Leakage-aware feature dataset construction from canonical v2 records.

Supervised examples require explicit pre-kickoff source observations and
independent post-kickoff result availability. Earlier matches enter a target's
rolling form only when their result was available before that target kickoff.
"""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime
from typing import Mapping, Sequence

from omegaplus_engine.data.schema_v2 import CanonicalMatchV2, to_feature_match_record
from omegaplus_engine.data.feature_snapshot import (
    FeatureValueSnapshot, build_feature_value_snapshot,
)
from omegaplus_engine.data.feature_temporal_evidence import FeatureTemporalEvidence
from omegaplus_engine.data.team_mapping import TeamMapping
from omegaplus_engine.features.pre_match import build_team_form_features


@dataclass(frozen=True, slots=True)
class FeatureExample:
    match_id: str
    kickoff_utc: datetime
    competition_id: str
    home_team: str
    away_team: str
    features: dict
    target_over_2_5: bool
    home_goals: int
    away_goals: int


@dataclass(frozen=True, slots=True)
class FeatureDataset:
    examples: tuple[FeatureExample, ...]
    input_rows: int
    timestamped_rows: int
    date_only_excluded: int
    evidence_excluded: int = 0
    unavailable_history_excluded: int = 0


def build_v2_feature_dataset(
    records: Sequence[CanonicalMatchV2],
    *,
    evidence_by_match: Mapping[str, FeatureTemporalEvidence],
    team_mapping: TeamMapping | None = None,
    window: int = 5,
) -> FeatureDataset:
    """Build examples only where target and every contributing feature are time-valid.

    Missing/invalid evidence excludes a target. Historical rows whose result
    was not available strictly before the target kickoff are not used in its
    rolling team-form features. Equal-kickoff fixtures cannot inform each other.
    """
    if not records:
        raise ValueError("records must not be empty")
    if len({row.match_id for row in records}) != len(records):
        raise ValueError("duplicate match_id values are not allowed")
    if isinstance(window, bool) or not isinstance(window, int) or window < 1:
        raise ValueError("window must be a positive integer")
    if not isinstance(evidence_by_match, Mapping):
        raise ValueError("evidence_by_match must be a mapping")

    timestamped = [row for row in records if row.date_precision == "timestamp" and row.kickoff_utc is not None]
    legacy_rows = [to_feature_match_record(row) for row in timestamped]
    mapping = team_mapping or TeamMapping()
    normalized = []
    for source, row in zip(timestamped, legacy_rows):
        normalized.append((
            source, row,
            mapping.resolve(row.home_team, provider=source.source, competition=source.competition_id),
            mapping.resolve(row.away_team, provider=source.source, competition=source.competition_id),
        ))

    eligible = {}
    evidence_excluded = 0
    for source, target, home_name, away_name in normalized:
        evidence = evidence_by_match.get(source.match_id)
        if not isinstance(evidence, FeatureTemporalEvidence) or not evidence.validates_fixture(target.kickoff_utc):
            evidence_excluded += 1
            continue
        eligible[source.match_id] = (source, target, home_name, away_name, evidence)

    examples = []
    unavailable_history_excluded = 0
    for source, target, home_name, away_name, target_evidence in eligible.values():
        history = []
        for historical_source, historical, _, _, historical_evidence in eligible.values():
            if historical.kickoff_utc >= target.kickoff_utc:
                continue
            if not historical_evidence.label_available_before(target.kickoff_utc):
                unavailable_history_excluded += 1
                continue
            history.append(type(historical)(
                match_id=historical.match_id,
                kickoff_utc=historical.kickoff_utc,
                competition=historical.competition,
                home_team=mapping.resolve(
                    historical.home_team, provider=historical_source.source,
                    competition=historical_source.competition_id,
                ),
                away_team=mapping.resolve(
                    historical.away_team, provider=historical_source.source,
                    competition=historical_source.competition_id,
                ),
                home_goals=historical.home_goals,
                away_goals=historical.away_goals,
                source=historical.source,
                retrieved_at_utc=historical.retrieved_at_utc,
            ))
        features = build_team_form_features(
            history, home_team=home_name, away_team=away_name,
            kickoff_utc=target.kickoff_utc, window=window,
        )
        features["temporal_evidence"] = {
            "source_observation_id": target_evidence.source_observation_id,
            "result_observation_id": target_evidence.result_observation_id,
            "source_observed_at_utc": target_evidence.source_observed_at_utc.isoformat(),
            "result_available_at_utc": target_evidence.result_available_at_utc.isoformat(),
        }
        examples.append(FeatureExample(
            match_id=source.match_id, kickoff_utc=target.kickoff_utc,
            competition_id=source.competition_id, home_team=home_name,
            away_team=away_name, features=features,
            target_over_2_5=source.over_2_5,
            home_goals=source.home_goals, away_goals=source.away_goals,
        ))

    examples.sort(key=lambda item: (item.kickoff_utc, item.match_id))
    return FeatureDataset(
        examples=tuple(examples), input_rows=len(records),
        timestamped_rows=len(timestamped),
        date_only_excluded=len(records) - len(timestamped),
        evidence_excluded=evidence_excluded,
        unavailable_history_excluded=unavailable_history_excluded,
    )


def snapshot_feature_dataset(
    dataset: FeatureDataset,
    *,
    dataset_id: str,
    feature_generation_version: str,
    source_dataset_sha256: str,
) -> FeatureValueSnapshot:
    """Create a model-input-only integrity snapshot, excluding labels and scores."""
    if not isinstance(dataset, FeatureDataset):
        raise ValueError("dataset must be a FeatureDataset")
    return build_feature_value_snapshot(
        dataset.examples, dataset_id=dataset_id,
        feature_generation_version=feature_generation_version,
        source_dataset_sha256=source_dataset_sha256,
    )
