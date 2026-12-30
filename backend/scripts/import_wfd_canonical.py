#!/usr/bin/env python3
"""Idempotently import the pinned WFD canonical CSV into OMEGAPLUS PostgreSQL.

Historical records are deliberately marked IMPORTED_ONLY. Date-only source rows
are not assigned invented kickoff times or result-publication timestamps and
are never made eligible for chronological model training by this importer.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
from typing import Any

import psycopg

PROVIDER = "world_football_database_v1"
DATASET_VERSION = "1.0.0"
DEFAULT_CSV = Path("/app/data/wfd/v1.0.0/data/matches.csv")


def sha256_bytes(value: bytes) -> str:
    return hashlib.sha256(value).hexdigest()


def as_int(value: str) -> int | None:
    value = (value or "").strip()
    return int(value) if value.isdigit() else None


def canonical_payload(row: dict[str, str]) -> dict[str, Any]:
    return {key: (value or "").strip() for key, value in row.items()}


def import_csv(csv_path: Path, database_url: str, dry_run: bool = False) -> dict[str, int]:
    inserted_raw = inserted_matches = skipped = 0
    with csv_path.open("r", encoding="utf-8-sig", newline="") as stream:
        reader = csv.DictReader(stream)
        required = {
            "match_id", "competition_id", "competition_name", "country", "season",
            "match_date", "home_team", "away_team", "home_goals", "away_goals",
            "retrieved_at_utc", "upstream_source", "upstream_source_url", "upstream_licence",
        }
        missing = required - set(reader.fieldnames or [])
        if missing:
            raise ValueError(f"Canonical CSV is missing columns: {sorted(missing)}")

        with psycopg.connect(database_url) as conn:
            with conn.cursor() as cur:
                for row in reader:
                    payload = canonical_payload(row)
                    source_id = payload["match_id"]
                    raw_json = json.dumps(payload, ensure_ascii=False, sort_keys=True)
                    raw_hash = sha256_bytes(raw_json.encode("utf-8"))
                    retrieved = payload["retrieved_at_utc"]
                    comp = payload["competition_id"]
                    home = payload["home_team"]
                    away = payload["away_team"]
                    date = payload["match_date"]
                    fingerprint_src = "|".join((comp, date, home.casefold(), away.casefold()))
                    fingerprint = sha256_bytes(fingerprint_src.encode("utf-8"))
                    match_id = "wfd-" + sha256_bytes((PROVIDER + "|" + source_id).encode())[:32]
                    provenance = json.dumps(
                        {
                            "dataset": "World Football Database",
                            "dataset_version": DATASET_VERSION,
                            "doi": "10.5281/zenodo.24420784",
                            "source_record_id": source_id,
                            "source": payload["source"],
                            "upstream_source": payload["upstream_source"],
                            "upstream_source_url": payload["upstream_source_url"],
                            "upstream_licence": payload["upstream_licence"],
                            "date_precision": payload["date_precision"],
                            "training_eligible": False,
                            "training_blocker": "No evidenced kickoff or result-publication timestamp.",
                        },
                        ensure_ascii=False,
                        sort_keys=True,
                    )
                    if dry_run:
                        skipped += 1
                        continue

                    cur.execute(
                        """INSERT INTO raw_imports
                        (id, source_provider, source_record_id, source_version, payload_json,
                         sha256_hash, retrieved_timestamp, source_observation_timestamp,
                         validation_status, validation_errors)
                        VALUES (%s,%s,%s,%s,%s,%s,%s,NULL,'IMPORTED_ONLY',
                                'Historical source import; temporal evidence unavailable')
                        ON CONFLICT (source_provider, source_record_id) DO NOTHING""",
                        (
                            "raw-" + match_id[4:], PROVIDER, source_id, DATASET_VERSION,
                            raw_json, raw_hash, retrieved,
                        ),
                    )
                    inserted_raw += cur.rowcount

                    cur.execute(
                        """INSERT INTO canonical_matches
                        (id, provider, provider_match_id, fingerprint, competition, season,
                         home_team, away_team, kickoff_timestamp, kickoff_epoch, match_status,
                         ft_home, ft_away, ht_home, ht_away, source_observation_timestamp,
                         result_availability_timestamp, retrieved_timestamp, validation_status,
                         chronology_status, data_provenance)
                        VALUES (%s,%s,%s,%s,%s,%s,%s,%s,NULL,NULL,'FINISHED',
                                %s,%s,NULL,NULL,NULL,NULL,%s,'IMPORTED_ONLY','IMPORTED_ONLY',%s)
                        ON CONFLICT (provider, provider_match_id) DO NOTHING""",
                        (
                            match_id, PROVIDER, source_id, fingerprint, comp,
                            payload["season"], home, away,
                            as_int(payload["home_goals"]), as_int(payload["away_goals"]),
                            retrieved, provenance,
                        ),
                    )
                    inserted_matches += cur.rowcount
            conn.commit()
    return {
        "csv_rows_seen": skipped if dry_run else inserted_raw + (0 if inserted_raw else 0),
        "raw_rows_inserted": inserted_raw,
        "canonical_rows_inserted": inserted_matches,
        "training_eligible_rows_added": 0,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--csv", type=Path, default=DEFAULT_CSV)
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()
    database_url = os.environ.get("DATABASE_URL", "")
    if not database_url.startswith(("postgres://", "postgresql://")):
        raise SystemExit("DATABASE_URL must point to PostgreSQL; SQLite imports are not supported.")
    if not args.csv.is_file():
        raise SystemExit(f"Canonical WFD CSV not found: {args.csv}")
    result = import_csv(args.csv, database_url, args.dry_run)
    print(json.dumps(result, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
