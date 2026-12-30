"""Independent temporal evidence required for supervised feature examples."""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone


def _utc(value: datetime, field: str) -> datetime:
    if not isinstance(value, datetime) or value.tzinfo is None or value.utcoffset() is None:
        raise ValueError(f"{field} must be a timezone-aware datetime")
    return value.astimezone(timezone.utc)


@dataclass(frozen=True, slots=True)
class FeatureTemporalEvidence:
    """Provider-observed pre-match snapshot and independently observed result time.

    Identifiers document provenance; this value object does not authenticate a
    provider or independently prove that the timestamps are truthful.
    """
    source_observation_id: str
    result_observation_id: str
    source_observed_at_utc: datetime
    result_available_at_utc: datetime

    def __post_init__(self) -> None:
        if not isinstance(self.source_observation_id, str) or not self.source_observation_id.strip():
            raise ValueError("source_observation_id must be non-empty")
        if not isinstance(self.result_observation_id, str) or not self.result_observation_id.strip():
            raise ValueError("result_observation_id must be non-empty")
        observed = _utc(self.source_observed_at_utc, "source_observed_at_utc")
        available = _utc(self.result_available_at_utc, "result_available_at_utc")
        object.__setattr__(self, "source_observed_at_utc", observed)
        object.__setattr__(self, "result_available_at_utc", available)

    def validates_fixture(self, kickoff_utc: datetime) -> bool:
        kickoff = _utc(kickoff_utc, "kickoff_utc")
        return self.source_observed_at_utc < kickoff < self.result_available_at_utc

    def label_available_before(self, cutoff_utc: datetime) -> bool:
        return self.result_available_at_utc < _utc(cutoff_utc, "cutoff_utc")
