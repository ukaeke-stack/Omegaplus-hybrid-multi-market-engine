"""Deterministic model-training lineage and prediction provenance helpers."""
from __future__ import annotations

from datetime import datetime, timezone
import hashlib
import json
from typing import Any, Mapping, Sequence


LINEAGE_SCHEMA = "omegaplus-training-lineage-v1"


def build_training_lineage(
    rows: Sequence[Mapping[str, Any]],
    *,
    training_cutoff_utc: datetime,
) -> dict[str, Any]:
    if not isinstance(training_cutoff_utc, datetime) or training_cutoff_utc.tzinfo is None or training_cutoff_utc.utcoffset() is None:
        raise ValueError("training_cutoff_utc must be timezone-aware")
    if not rows:
        raise ValueError("cannot create training lineage for an empty dataset")

    fields = (
        "id", "kickoff_timestamp", "source_observation_timestamp",
        "result_availability_timestamp", "home_team", "away_team",
        "ft_home", "ft_away", "competition",
    )
    canonical_rows = []
    max_kickoff: datetime | None = None
    for index, row in enumerate(rows):
        item = {field: row.get(field) for field in fields}
        for field in ("ft_home", "ft_away"):
            value = item[field]
            if isinstance(value, bool) or not isinstance(value, int):
                raise ValueError(f"rows[{index}].{field} must be an integer")
        for field in ("id", "kickoff_timestamp", "source_observation_timestamp", "result_availability_timestamp", "home_team", "away_team", "competition"):
            if not isinstance(item[field], str) or not item[field].strip():
                raise ValueError(f"rows[{index}].{field} must be non-empty")
        try:
            kickoff = datetime.fromisoformat(item["kickoff_timestamp"].replace("Z", "+00:00"))
        except ValueError as exc:
            raise ValueError(f"rows[{index}].kickoff_timestamp is invalid") from exc
        if kickoff.tzinfo is None or kickoff.utcoffset() is None:
            raise ValueError(f"rows[{index}].kickoff_timestamp must be timezone-aware")
        kickoff = kickoff.astimezone(timezone.utc)
        max_kickoff = kickoff if max_kickoff is None or kickoff > max_kickoff else max_kickoff
        canonical_rows.append(item)

    canonical_rows.sort(key=lambda item: (item["kickoff_timestamp"], item["id"]))
    encoded = json.dumps(canonical_rows, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    cutoff = training_cutoff_utc.astimezone(timezone.utc)
    return {
        "schema": LINEAGE_SCHEMA,
        "dataset_sha256": hashlib.sha256(encoded.encode("utf-8")).hexdigest(),
        "dataset_rows": len(canonical_rows),
        "training_cutoff_utc": cutoff.isoformat(),
        "max_training_kickoff_utc": max_kickoff.isoformat() if max_kickoff else None,
        "feature_method": "competition_and_team_goal_history; no independently timestamped per-fixture feature snapshots",
    }


def encode_training_lineage(lineage: Mapping[str, Any], *, rho: float, walk_forward_folds: int) -> str:
    if lineage.get("schema") != LINEAGE_SCHEMA:
        raise ValueError("unsupported training lineage schema")
    payload = dict(lineage)
    payload["rho"] = float(rho)
    payload["walk_forward_folds"] = int(walk_forward_folds)
    return json.dumps(payload, sort_keys=True, separators=(",", ":"), ensure_ascii=False)


def prediction_provenance(notes: str | None, *, source: str) -> str:
    if not isinstance(notes, str) or not notes.strip():
        raise ValueError("Champion model has no persisted training lineage; retraining is required.")
    try:
        payload = json.loads(notes)
    except (TypeError, json.JSONDecodeError) as exc:
        raise ValueError("Champion model training lineage is missing or invalid; retraining is required.") from exc
    if not isinstance(payload, dict) or payload.get("schema") != LINEAGE_SCHEMA:
        raise ValueError("Champion model training lineage is missing or invalid; retraining is required.")
    digest = payload.get("dataset_sha256")
    count = payload.get("dataset_rows")
    cutoff = payload.get("training_cutoff_utc")
    if (
        not isinstance(digest, str)
        or len(digest) != 64
        or any(char not in "0123456789abcdef" for char in digest)
        or isinstance(count, bool)
        or not isinstance(count, int)
        or count < 1
        or not isinstance(cutoff, str)
    ):
        raise ValueError("Champion model training lineage is incomplete; retraining is required.")
    return (
        f"{source}; training_dataset_sha256={digest}; "
        f"training_rows={count}; training_cutoff_utc={cutoff}; "
        f"feature_method={payload.get('feature_method', 'unspecified')}"
    )
