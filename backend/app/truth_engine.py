"""
Football Data Truth Engine for OMEGAPLUS HYBRID.

Separates data strictly into 5 auditable stages:
1. raw_imports (immutable raw payload + SHA-256 hash)
2. canonical_matches (validated, deduplicated, fingerprint-reconciled)
3. TRAINING_ELIGIBLE (strict: exact kickoff + valid FT score + provenance +
   pre-kickoff source observation + post-kickoff result availability — never invents timestamps!)
4. predictions_vault (append-only published predictions)
5. settlements (market-specific win/loss/push/void outcomes)
"""

from __future__ import annotations

import hashlib
import re
import time
from dataclasses import asdict, dataclass, field
from datetime import datetime, timezone
from typing import Any, Optional

from .db import OmegaDatabase, safe_json_dumps

STATUS_VALIDATED = "VALIDATED"
STATUS_REJECTED = "REJECTED"

CHRONO_TRAINING_ELIGIBLE = "TRAINING_ELIGIBLE"
CHRONO_STATISTICALLY_USABLE = "STATISTICALLY_USABLE"
CHRONO_IMPORTED_ONLY = "IMPORTED_ONLY"


def _now_iso() -> str:
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())


def normalize_team_name(name: str) -> str:
    clean = re.sub(r"\b(fc|cf|sc|ac|afc|ssc|cd|ud|sd)\b", "", (name or "").lower())
    return re.sub(r"[^a-z0-9]+", "_", clean).strip("_")


def parse_iso_to_epoch(ts: Optional[str]) -> Optional[int]:
    if not ts:
        return None
    clean = ts.strip()
    if len(clean) < 16 or ("T" not in clean and " " not in clean):
        # Date-only string has NO exact kickoff timestamp — do NOT invent one.
        return None
    try:
        normalized = clean.replace("Z", "+00:00").replace(" ", "T")
        dt = datetime.fromisoformat(normalized)
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=timezone.utc)
        return int(dt.timestamp())
    except ValueError:
        return None


def compute_match_fingerprint(home_team: str, away_team: str, date_str: str) -> str:
    h = normalize_team_name(home_team)
    a = normalize_team_name(away_team)
    d = (date_str or "")[:10]
    return f"{h}__vs__{a}__{d}"


@dataclass
class RawMatchInput:
    provider: str
    provider_match_id: str
    competition: str
    season: str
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


@dataclass
class IngestionReport:
    raw_received: int = 0
    raw_inserted: int = 0
    canonical_validated: int = 0
    training_eligible: int = 0
    statistically_usable: int = 0
    imported_only: int = 0
    duplicates_skipped: int = 0
    rejected: int = 0
    rejection_reasons: list[str] = field(default_factory=list)


def validate_and_classify(item: RawMatchInput) -> tuple[bool, str, Optional[int], list[str]]:
    errors: list[str] = []
    if not item.provider.strip():
        errors.append("missing_provider")
    if not item.provider_match_id.strip():
        errors.append("missing_match_id")
    if not item.competition.strip():
        errors.append("missing_competition")
    if not item.home_team.strip() or not item.away_team.strip():
        errors.append("missing_team_name")
    if item.home_team.strip().lower() == item.away_team.strip().lower() and item.home_team.strip():
        errors.append("identical_home_and_away_team")

    if item.ft_home is not None and item.ft_home < 0:
        errors.append("negative_ft_home")
    if item.ft_away is not None and item.ft_away < 0:
        errors.append("negative_ft_away")
    if item.ht_home is not None and item.ht_home < 0:
        errors.append("negative_ht_home")
    if item.ht_away is not None and item.ht_away < 0:
        errors.append("negative_ht_away")

    if errors:
        return False, CHRONO_IMPORTED_ONLY, None, errors

    kickoff_epoch = parse_iso_to_epoch(item.kickoff_timestamp)
    observation_epoch = parse_iso_to_epoch(item.source_observation_timestamp)
    result_epoch = parse_iso_to_epoch(item.result_availability_timestamp)
    has_ft = item.ft_home is not None and item.ft_away is not None
    is_finished = item.match_status.upper() in {"FT", "AET", "PEN", "FINISHED"}
    has_date = bool((item.kickoff_timestamp or item.match_date or "").strip())

    # Strict chronology: the feature/source observation must predate kickoff,
    # and the independently observed result must postdate kickoff. A historical
    # fetch performed after the match cannot be relabelled as a pre-match snapshot.
    if (
        is_finished
        and has_ft
        and kickoff_epoch is not None
        and observation_epoch is not None
        and result_epoch is not None
        and observation_epoch < kickoff_epoch
        and result_epoch > kickoff_epoch
    ):
        return True, CHRONO_TRAINING_ELIGIBLE, kickoff_epoch, []
    if is_finished and has_ft and has_date:
        return True, CHRONO_STATISTICALLY_USABLE, kickoff_epoch, []
    return True, CHRONO_IMPORTED_ONLY, kickoff_epoch, []


def ingest_matches(
    db: OmegaDatabase,
    records: list[RawMatchInput],
    *,
    trusted_server_observation: bool = False,
) -> IngestionReport:
    """Ingest records; only server-observed provider snapshots may qualify for training.

    Public dataset-ingest callers can submit timestamps and provenance strings, but
    those claims are not independent evidence. The API-Football server adapter is
    the only current caller permitted to assert its own observation chronology.
    """
    report = IngestionReport(raw_received=len(records))
    retrieved_ts = _now_iso()

    for rec in records:
        raw_payload = safe_json_dumps(asdict(rec))
        sha_hash = hashlib.sha256(raw_payload.encode("utf-8")).hexdigest()
        raw_id = f"raw-{rec.provider}-{rec.provider_match_id}"
        valid, chrono_status, kickoff_epoch, errors = validate_and_classify(rec)

        # Keep every distinct provider observation, including later result updates.
        # raw_imports remains the first-seen immutable record; this event ledger
        # preserves the full append-only evidence sequence for audit/replay.
        raw_event_id = f"raw-event-{rec.provider}-{rec.provider_match_id}-{sha_hash[:16]}"
        db.execute(
            "INSERT INTO raw_import_events (id, source_provider, source_record_id, source_version, payload_json, sha256_hash, retrieved_timestamp, source_observation_timestamp, result_availability_timestamp, validation_status, validation_errors, trusted_server_observation) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
            "ON CONFLICT (source_provider, source_record_id, sha256_hash) DO NOTHING",
            (
                raw_event_id,
                rec.provider,
                rec.provider_match_id,
                rec.source_version,
                raw_payload,
                sha_hash,
                retrieved_ts,
                rec.source_observation_timestamp,
                rec.result_availability_timestamp,
                STATUS_VALIDATED if valid else STATUS_REJECTED,
                ",".join(errors),
                db.bool_param(trusted_server_observation),
            ),
        )
        if valid and chrono_status == CHRONO_TRAINING_ELIGIBLE and not trusted_server_observation:
            chrono_status = CHRONO_STATISTICALLY_USABLE

        existing_raw = db.fetch_one(
            "SELECT id, sha256_hash FROM raw_imports WHERE source_provider = ? AND source_record_id = ?",
            (rec.provider, rec.provider_match_id),
        )
        if existing_raw is None:
            db.execute(
                "INSERT INTO raw_imports (id, source_provider, source_record_id, source_version, payload_json, sha256_hash, retrieved_timestamp, source_observation_timestamp, validation_status, validation_errors) "
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (
                    raw_id,
                    rec.provider,
                    rec.provider_match_id,
                    rec.source_version,
                    raw_payload,
                    sha_hash,
                    retrieved_ts,
                    rec.source_observation_timestamp,
                    STATUS_VALIDATED if valid else STATUS_REJECTED,
                    ",".join(errors),
                ),
            )
            report.raw_inserted += 1

        if not valid:
            report.rejected += 1
            if len(report.rejection_reasons) < 15:
                report.rejection_reasons.append(f"{rec.provider_match_id}: {','.join(errors)}")
            continue

        date_ref = (rec.kickoff_timestamp or rec.match_date or "")[:10]
        fingerprint = compute_match_fingerprint(rec.home_team, rec.away_team, date_ref)
        canonical_id = f"cm-{rec.provider}-{rec.provider_match_id}"

        existing_by_provider = db.fetch_one(
            "SELECT id, match_status, ft_home, ft_away, chronology_status, source_observation_timestamp FROM canonical_matches WHERE provider = ? AND provider_match_id = ?",
            (rec.provider, rec.provider_match_id),
        )
        if existing_by_provider is not None:
            # Only the backend's own provider adapter may reconcile a trusted
            # pre-match fixture with a later result. Public uploads cannot
            # overwrite the score or chronology of an already observed fixture.
            if (
                existing_by_provider["ft_home"] is None
                and rec.ft_home is not None
                and not trusted_server_observation
            ):
                report.duplicates_skipped += 1
                continue

            # Reconcile result update if a previously upcoming match is now finished
            if existing_by_provider["ft_home"] is None and rec.ft_home is not None:
                # Preserve the original pre-match observation from the first
                # ingestion; the result update itself is a later observation.
                original_observation = existing_by_provider.get("source_observation_timestamp")
                effective_rec = RawMatchInput(
                    **{
                        **asdict(rec),
                        "source_observation_timestamp": original_observation or rec.source_observation_timestamp,
                    }
                )
                _, updated_chrono_status, _, _ = validate_and_classify(effective_rec)
                if updated_chrono_status == CHRONO_TRAINING_ELIGIBLE and not trusted_server_observation:
                    updated_chrono_status = CHRONO_STATISTICALLY_USABLE
                db.execute(
                    "UPDATE canonical_matches SET match_status = ?, ft_home = ?, ft_away = ?, ht_home = ?, ht_away = ?, "
                    "corners_home = ?, corners_away = ?, cards_home = ?, cards_away = ?, shots_home = ?, shots_away = ?, "
                    "shots_on_target_home = ?, shots_on_target_away = ?, result_availability_timestamp = ?, chronology_status = ?, retrieved_timestamp = ? "
                    "WHERE id = ?",
                    (
                        rec.match_status.upper(),
                        rec.ft_home,
                        rec.ft_away,
                        rec.ht_home,
                        rec.ht_away,
                        rec.corners_home,
                        rec.corners_away,
                        rec.cards_home,
                        rec.cards_away,
                        rec.shots_home,
                        rec.shots_away,
                        rec.shots_on_target_home,
                        rec.shots_on_target_away,
                        rec.result_availability_timestamp,
                        updated_chrono_status,
                        retrieved_ts,
                        existing_by_provider["id"],
                    ),
                )
            else:
                report.duplicates_skipped += 1
            continue

        # Cross-provider fingerprint dedup when date is known
        if date_ref:
            existing_fp = db.fetch_one(
                "SELECT id, provider FROM canonical_matches WHERE fingerprint = ?",
                (fingerprint,),
            )
            if existing_fp is not None:
                report.duplicates_skipped += 1
                continue

        provenance = rec.data_provenance or f"{rec.provider} (v{rec.source_version})"
        db.execute(
            "INSERT INTO canonical_matches ("
            "id, provider, provider_match_id, fingerprint, competition, season, home_team, away_team, "
            "kickoff_timestamp, kickoff_epoch, match_status, ft_home, ft_away, ht_home, ht_away, "
            "corners_home, corners_away, cards_home, cards_away, shots_home, shots_away, "
            "shots_on_target_home, shots_on_target_away, odds_home, odds_draw, odds_away, "
            "source_observation_timestamp, result_availability_timestamp, retrieved_timestamp, "
            "validation_status, chronology_status, data_provenance"
            ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (
                canonical_id,
                rec.provider,
                rec.provider_match_id,
                fingerprint,
                rec.competition,
                rec.season,
                rec.home_team,
                rec.away_team,
                rec.kickoff_timestamp,
                kickoff_epoch,
                rec.match_status.upper(),
                rec.ft_home,
                rec.ft_away,
                rec.ht_home,
                rec.ht_away,
                rec.corners_home,
                rec.corners_away,
                rec.cards_home,
                rec.cards_away,
                rec.shots_home,
                rec.shots_away,
                rec.shots_on_target_home,
                rec.shots_on_target_away,
                rec.odds_home,
                rec.odds_draw,
                rec.odds_away,
                rec.source_observation_timestamp,
                rec.result_availability_timestamp,
                retrieved_ts,
                STATUS_VALIDATED,
                chrono_status,
                provenance,
            ),
        )
        report.canonical_validated += 1
        if chrono_status == CHRONO_TRAINING_ELIGIBLE:
            report.training_eligible += 1
        elif chrono_status == CHRONO_STATISTICALLY_USABLE:
            report.statistically_usable += 1
        else:
            report.imported_only += 1

    db.record_audit(
        "truth_engine_ingest",
        f"Ingested {report.raw_received} rows: {report.canonical_validated} validated, "
        f"{report.training_eligible} training-eligible, {report.statistically_usable} statistically usable, "
        f"{report.imported_only} imported-only, {report.duplicates_skipped} duplicates, {report.rejected} rejected.",
        "ok" if report.rejected == 0 else "warn",
    )
    return report
