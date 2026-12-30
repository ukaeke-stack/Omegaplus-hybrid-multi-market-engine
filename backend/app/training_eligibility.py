"""Defensive timestamp gate for rows selected by the model-training route."""
from __future__ import annotations

from datetime import datetime, timezone
from typing import Mapping, Any


def _parse_aware_utc(value: Any) -> datetime | None:
    if not isinstance(value, str) or not value.strip():
        return None
    try:
        parsed = datetime.fromisoformat(value.strip().replace("Z", "+00:00"))
    except ValueError:
        return None
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        return None
    return parsed.astimezone(timezone.utc)


def canonical_row_is_trainable(row: Mapping[str, Any], *, training_cutoff_utc: datetime) -> bool:
    """Require explicit observation chronology and label availability before fit cutoff."""
    if not isinstance(training_cutoff_utc, datetime) or training_cutoff_utc.tzinfo is None or training_cutoff_utc.utcoffset() is None:
        raise ValueError("training_cutoff_utc must be timezone-aware")
    cutoff = training_cutoff_utc.astimezone(timezone.utc)
    kickoff = _parse_aware_utc(row.get("kickoff_timestamp"))
    observed = _parse_aware_utc(row.get("source_observation_timestamp"))
    available = _parse_aware_utc(row.get("result_availability_timestamp"))
    if kickoff is None or observed is None or available is None:
        return False
    return observed < kickoff < available < cutoff
