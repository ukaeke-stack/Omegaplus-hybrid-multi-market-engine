"""Fail-closed validation for production pre-match prediction requests."""
from __future__ import annotations

from datetime import datetime, timezone
from typing import Any, Mapping


def _aware_utc(value: Any) -> datetime | None:
    if not isinstance(value, str) or not value.strip():
        return None
    try:
        parsed = datetime.fromisoformat(value.strip().replace("Z", "+00:00"))
    except ValueError:
        return None
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        return None
    return parsed.astimezone(timezone.utc)


def validate_pre_match_fixture(
    fixture: Mapping[str, Any],
    *,
    generated_at_utc: datetime,
    requested_kickoff_timestamp: str | None = None,
    requested_competition: str | None = None,
    requested_home_team: str | None = None,
    requested_away_team: str | None = None,
    model_trained_at_epoch: int | None = None,
) -> tuple[bool, str]:
    """Require a known upcoming fixture observed before kickoff and a prior model."""
    if not isinstance(generated_at_utc, datetime) or generated_at_utc.tzinfo is None or generated_at_utc.utcoffset() is None:
        raise ValueError("generated_at_utc must be timezone-aware")
    generated = generated_at_utc.astimezone(timezone.utc)
    kickoff = _aware_utc(fixture.get("kickoff_timestamp"))
    observed = _aware_utc(fixture.get("source_observation_timestamp"))
    status = str(fixture.get("match_status") or "").strip().upper()
    if kickoff is None:
        return False, "Fixture has no exact timezone-aware kickoff timestamp."
    if observed is None:
        return False, "Fixture has no timezone-aware source observation timestamp."
    if status not in {"NS", "TBD", "UPCOMING"}:
        return False, "Fixture is not in an upcoming status."
    if not observed < generated:
        return False, "Fixture source observation was not available before prediction generation."
    if not generated < kickoff:
        return False, "Prediction generation must occur strictly before kickoff."
    if requested_kickoff_timestamp is not None:
        requested = _aware_utc(requested_kickoff_timestamp)
        if requested is None or requested != kickoff:
            return False, "Requested kickoff does not match the canonical fixture kickoff."
    for field, requested_value in (
        ("competition", requested_competition),
        ("home_team", requested_home_team),
        ("away_team", requested_away_team),
    ):
        if requested_value is not None and str(fixture.get(field) or "").strip().casefold() != requested_value.strip().casefold():
            return False, f"Requested {field} does not match the canonical fixture."
    if isinstance(model_trained_at_epoch, bool) or not isinstance(model_trained_at_epoch, int):
        return False, "Champion model training timestamp is missing or invalid."
    if model_trained_at_epoch > int(generated.timestamp()):
        return False, "Champion model was trained after prediction generation."
    return True, "Pre-match chronology validated."
