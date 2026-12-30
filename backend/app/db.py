"""
Unified Database Layer for OMEGAPLUS HYBRID Backend.

Supports:
- PostgreSQL 16 via psycopg (when DATABASE_URL starts with postgres:// or postgresql://)
- Local SQLite (stdlib sqlite3) for zero-dependency local dev/tests when DATABASE_URL is unset
  or starts with sqlite://.

Honesty rule: health/readiness telemetry always reports the exact active engine
("postgresql" vs "sqlite_local") so local SQLite is never misrepresented as PostgreSQL.
"""

from __future__ import annotations

import json
import os
import sqlite3
import threading
import time
import uuid
from contextlib import contextmanager
from pathlib import Path
from typing import Any, Iterator, Optional

from .logging_utils import get_logger, redact_log_text

logger = get_logger("omegaplus.db")

_SQLITE_SCHEMA = """
CREATE TABLE IF NOT EXISTS schema_migrations (
    version TEXT PRIMARY KEY,
    applied_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS provider_credentials (
    provider TEXT PRIMARY KEY,
    ciphertext TEXT,
    masked_preview TEXT,
    storage_mode TEXT NOT NULL,
    last_success_iso TEXT,
    last_failure_iso TEXT,
    last_error_redacted TEXT,
    subscription_plan TEXT,
    rate_limit_remaining INTEGER,
    rate_limit_limit INTEGER,
    updated_epoch INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS countries (
    name TEXT PRIMARY KEY,
    code TEXT DEFAULT '',
    flag_url TEXT DEFAULT '',
    retrieved_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS competitions (
    id TEXT PRIMARY KEY,
    provider TEXT NOT NULL,
    provider_league_id TEXT NOT NULL,
    canonical_key TEXT NOT NULL,
    name TEXT NOT NULL,
    country TEXT NOT NULL,
    league_type TEXT DEFAULT 'League',
    season TEXT DEFAULT '',
    sync_enabled INTEGER NOT NULL DEFAULT 0,
    retrieved_at TEXT NOT NULL,
    UNIQUE (provider, provider_league_id)
);

CREATE TABLE IF NOT EXISTS teams (
    id TEXT PRIMARY KEY,
    provider TEXT NOT NULL,
    provider_team_id TEXT NOT NULL,
    name TEXT NOT NULL,
    code TEXT DEFAULT '',
    country TEXT DEFAULT '',
    venue_name TEXT DEFAULT '',
    retrieved_at TEXT NOT NULL,
    UNIQUE (provider, provider_team_id)
);

CREATE TABLE IF NOT EXISTS raw_imports (
    id TEXT PRIMARY KEY,
    source_provider TEXT NOT NULL,
    source_record_id TEXT NOT NULL,
    source_version TEXT DEFAULT '1.0',
    payload_json TEXT NOT NULL,
    sha256_hash TEXT NOT NULL,
    retrieved_timestamp TEXT NOT NULL,
    source_observation_timestamp TEXT,
    validation_status TEXT NOT NULL DEFAULT 'RAW',
    validation_errors TEXT DEFAULT '',
    UNIQUE (source_provider, source_record_id)
);

CREATE TABLE IF NOT EXISTS raw_import_events (
    id TEXT PRIMARY KEY,
    source_provider TEXT NOT NULL,
    source_record_id TEXT NOT NULL,
    source_version TEXT DEFAULT '1.0',
    payload_json TEXT NOT NULL,
    sha256_hash TEXT NOT NULL,
    retrieved_timestamp TEXT NOT NULL,
    source_observation_timestamp TEXT,
    result_availability_timestamp TEXT,
    validation_status TEXT NOT NULL DEFAULT 'RAW',
    validation_errors TEXT DEFAULT '',
    trusted_server_observation INTEGER NOT NULL DEFAULT 0,
    UNIQUE (source_provider, source_record_id, sha256_hash)
);

CREATE INDEX IF NOT EXISTS idx_raw_import_events_record
    ON raw_import_events(source_provider, source_record_id, retrieved_timestamp);

CREATE TABLE IF NOT EXISTS canonical_matches (
    id TEXT PRIMARY KEY,
    provider TEXT NOT NULL,
    provider_match_id TEXT NOT NULL,
    fingerprint TEXT NOT NULL,
    competition TEXT NOT NULL,
    season TEXT NOT NULL,
    home_team TEXT NOT NULL,
    away_team TEXT NOT NULL,
    kickoff_timestamp TEXT,
    kickoff_epoch INTEGER,
    match_status TEXT NOT NULL,
    ft_home INTEGER,
    ft_away INTEGER,
    ht_home INTEGER,
    ht_away INTEGER,
    corners_home INTEGER,
    corners_away INTEGER,
    cards_home INTEGER,
    cards_away INTEGER,
    shots_home INTEGER,
    shots_away INTEGER,
    shots_on_target_home INTEGER,
    shots_on_target_away INTEGER,
    odds_home REAL,
    odds_draw REAL,
    odds_away REAL,
    source_observation_timestamp TEXT,
    result_availability_timestamp TEXT,
    retrieved_timestamp TEXT NOT NULL,
    validation_status TEXT NOT NULL,
    chronology_status TEXT NOT NULL,
    data_provenance TEXT NOT NULL,
    UNIQUE (provider, provider_match_id)
);

CREATE INDEX IF NOT EXISTS idx_canonical_fp ON canonical_matches(fingerprint);
CREATE INDEX IF NOT EXISTS idx_canonical_chrono ON canonical_matches(chronology_status, kickoff_epoch);

CREATE TABLE IF NOT EXISTS predictions_vault (
    id TEXT PRIMARY KEY,
    fixture_id TEXT NOT NULL,
    competition TEXT NOT NULL,
    home_team TEXT NOT NULL,
    away_team TEXT NOT NULL,
    kickoff_timestamp TEXT,
    market TEXT NOT NULL,
    selection TEXT NOT NULL,
    probability REAL NOT NULL,
    implied_fair_odds REAL,
    bookmaker_odds REAL,
    model_id TEXT NOT NULL,
    model_version TEXT NOT NULL,
    data_provenance TEXT NOT NULL,
    analysis_timestamp TEXT NOT NULL,
    confidence_level TEXT NOT NULL,
    data_limitations TEXT DEFAULT '',
    training_eligible INTEGER NOT NULL DEFAULT 0,
    UNIQUE (fixture_id, market, selection, model_id, model_version)
);

CREATE TABLE IF NOT EXISTS settlements (
    prediction_id TEXT PRIMARY KEY,
    fixture_id TEXT NOT NULL,
    settlement_status TEXT NOT NULL,
    actual_outcome TEXT NOT NULL,
    actual_score TEXT,
    settled_at TEXT NOT NULL,
    settlement_source TEXT NOT NULL,
    payout_roi_unit REAL
);

CREATE TABLE IF NOT EXISTS model_versions (
    version_id TEXT PRIMARY KEY,
    model_name TEXT NOT NULL,
    family TEXT NOT NULL,
    status TEXT NOT NULL,
    trained_flag INTEGER NOT NULL DEFAULT 0,
    train_size INTEGER NOT NULL DEFAULT 0,
    val_size INTEGER NOT NULL DEFAULT 0,
    test_size INTEGER NOT NULL DEFAULT 0,
    brier_score REAL,
    log_loss REAL,
    ece REAL,
    accuracy REAL,
    roi_pct REAL,
    artifact_json TEXT,
    trained_at_epoch INTEGER,
    notes TEXT DEFAULT ''
);

CREATE TABLE IF NOT EXISTS experiment_runs (
    run_id TEXT PRIMARY KEY,
    model_name TEXT NOT NULL,
    family TEXT NOT NULL,
    dataset_size INTEGER NOT NULL,
    walk_forward_folds INTEGER NOT NULL DEFAULT 0,
    brier_score REAL,
    log_loss REAL,
    ece REAL,
    roi_pct REAL,
    promoted INTEGER NOT NULL DEFAULT 0,
    notes TEXT DEFAULT '',
    created_at_epoch INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS background_jobs (
    job_id TEXT PRIMARY KEY,
    job_type TEXT NOT NULL,
    idempotency_key TEXT,
    status TEXT NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 1,
    started_at_epoch INTEGER NOT NULL,
    finished_at_epoch INTEGER,
    summary TEXT DEFAULT '',
    error_redacted TEXT DEFAULT ''
);

CREATE TABLE IF NOT EXISTS job_locks (
    lock_name TEXT PRIMARY KEY,
    owner_id TEXT NOT NULL,
    acquired_at_epoch INTEGER NOT NULL,
    expires_at_epoch INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS audit_logs (
    id TEXT PRIMARY KEY,
    category TEXT NOT NULL,
    message_redacted TEXT NOT NULL,
    status TEXT NOT NULL,
    operator TEXT NOT NULL DEFAULT 'system',
    timestamp_epoch INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS sportybet_bookings (
    id TEXT PRIMARY KEY,
    share_code TEXT NOT NULL,
    share_url TEXT NOT NULL,
    deadline_epoch INTEGER,
    selections_count INTEGER NOT NULL,
    combined_odds REAL NOT NULL,
    selections_json TEXT NOT NULL,
    outcomes_json TEXT NOT NULL,
    unavailable_json TEXT DEFAULT '[]',
    status TEXT NOT NULL,
    idempotency_key TEXT UNIQUE,
    created_at_epoch INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_sportybet_code ON sportybet_bookings(share_code);
CREATE INDEX IF NOT EXISTS idx_sportybet_created ON sportybet_bookings(created_at_epoch DESC);
"""


def _now_iso() -> str:
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())


class OmegaDatabase:
    def __init__(self, database_url: Optional[str] = None, sqlite_path: Optional[Path] = None):
        raw_url = (database_url if database_url is not None else os.environ.get("DATABASE_URL", "")).strip()
        self.database_url = raw_url
        self._lock = threading.RLock()
        self.is_postgres = raw_url.startswith("postgres://") or raw_url.startswith("postgresql://")

        if self.is_postgres:
            self.engine = "postgresql"
            self.sqlite_path: Optional[Path] = None
        else:
            self.engine = "sqlite_local"
            default_dir = Path(os.environ.get("OMEGA_REGISTRY_DIR") or "/tmp/omega_registry")
            default_dir.mkdir(parents=True, exist_ok=True)
            if raw_url.startswith("sqlite:///"):
                self.sqlite_path = Path(raw_url.removeprefix("sqlite:///"))
            else:
                self.sqlite_path = sqlite_path or (default_dir / "omegaplus_backend.db")
            self.sqlite_path.parent.mkdir(parents=True, exist_ok=True)

        self.migrations_applied = False
        self.last_error: Optional[str] = None

    def _ph(self) -> str:
        return "%s" if self.is_postgres else "?"

    def bool_param(self, value: bool) -> Any:
        """Returns a native bool for PostgreSQL BOOLEAN columns or 1/0 for SQLite."""
        return bool(value) if self.is_postgres else (1 if value else 0)

    def bool_literal(self, value: bool) -> str:
        """Returns a SQL boolean literal compatible with PostgreSQL and SQLite."""
        if self.is_postgres:
            return "TRUE" if value else "FALSE"
        return "1" if value else "0"

    @contextmanager
    def connect(self) -> Iterator[Any]:
        if self.is_postgres:
            import psycopg
            from psycopg.rows import dict_row

            conn = psycopg.connect(self.database_url, row_factory=dict_row, connect_timeout=8)
            try:
                yield conn
                conn.commit()
            except Exception:
                conn.rollback()
                raise
            finally:
                conn.close()
        else:
            assert self.sqlite_path is not None
            with self._lock:
                conn = sqlite3.connect(str(self.sqlite_path), timeout=10.0)
                conn.row_factory = sqlite3.Row
                try:
                    yield conn
                    conn.commit()
                except Exception:
                    conn.rollback()
                    raise
                finally:
                    conn.close()

    def run_migrations(self) -> bool:
        try:
            migrations_dir = Path(__file__).resolve().parent.parent / "migrations"
            if self.is_postgres:
                with self.connect() as conn:
                    with conn.cursor() as cur:
                        for fname, ver in (
                            ("001_initial_schema.sql", "001_initial_schema"),
                            ("002_sportybet_bookings.sql", "002_sportybet_bookings"),
                            ("003_raw_import_events.sql", "003_raw_import_events"),
                        ):
                            if ver != "001_initial_schema":
                                cur.execute("SELECT 1 FROM schema_migrations WHERE version = %s", (ver,))
                                if cur.fetchone() is not None:
                                    continue
                            ddl = (migrations_dir / fname).read_text(encoding="utf-8")
                            cur.execute(ddl)
                            cur.execute(
                                "INSERT INTO schema_migrations (version) VALUES (%s) ON CONFLICT (version) DO NOTHING",
                                (ver,),
                            )
            else:
                with self.connect() as conn:
                    conn.executescript(_SQLITE_SCHEMA)
                    for ver in ("001_initial_schema", "002_sportybet_bookings"):
                        conn.execute(
                            "INSERT OR IGNORE INTO schema_migrations (version, applied_at) VALUES (?, ?)",
                            (ver, _now_iso()),
                        )
                    migration_003_applied = conn.execute(
                        "SELECT 1 FROM schema_migrations WHERE version = ?",
                        ("003_raw_import_events",),
                    ).fetchone()
                    if migration_003_applied is None:
                        conn.execute(
                            "UPDATE canonical_matches SET chronology_status = 'STATISTICALLY_USABLE' "
                            "WHERE chronology_status = 'TRAINING_ELIGIBLE'"
                        )
                        conn.execute(
                            "INSERT INTO raw_import_events (id, source_provider, source_record_id, source_version, payload_json, sha256_hash, retrieved_timestamp, source_observation_timestamp, result_availability_timestamp, validation_status, validation_errors, trusted_server_observation) "
                            "SELECT 'legacy-' || id, source_provider, source_record_id, source_version, payload_json, sha256_hash, retrieved_timestamp, source_observation_timestamp, NULL, validation_status, validation_errors, 0 "
                            "FROM raw_imports WHERE 1 ON CONFLICT (source_provider, source_record_id, sha256_hash) DO NOTHING"
                        )
                        conn.execute(
                            "INSERT INTO schema_migrations (version, applied_at) VALUES (?, ?)",
                            ("003_raw_import_events", _now_iso()),
                        )
            self.migrations_applied = True
            self.last_error = None
            logger.info("Database migrations applied cleanly (engine=%s)", self.engine)
            return True
        except Exception as exc:
            self.last_error = redact_log_text(str(exc))
            logger.error("Migration failed (engine=%s): %s", self.engine, self.last_error)
            return False

    def health_check(self) -> dict[str, Any]:
        try:
            with self.connect() as conn:
                cur = conn.cursor()
                cur.execute("SELECT version FROM schema_migrations ORDER BY version")
                rows = cur.fetchall()
                migrations = [r["version"] for r in rows]
                database_name = None
                if self.is_postgres:
                    cur.execute("SELECT current_database() AS database_name")
                    database_row = cur.fetchone()
                    database_name = database_row["database_name"] if database_row else None
            return {
                "healthy": True,
                "engine": self.engine,
                "postgres_connected": self.is_postgres,
                "database_name": database_name,
                "migrations": migrations,
                "last_error": None,
            }
        except Exception as exc:
            safe = redact_log_text(str(exc))
            return {
                "healthy": False,
                "engine": self.engine,
                "postgres_connected": False,
                "migrations": [],
                "last_error": safe,
            }

    def execute(self, sql: str, params: tuple = ()) -> None:
        query = sql.replace("?", self._ph()) if self.is_postgres else sql
        with self.connect() as conn:
            cur = conn.cursor()
            cur.execute(query, params)

    def fetch_all(self, sql: str, params: tuple = ()) -> list[dict[str, Any]]:
        query = sql.replace("?", self._ph()) if self.is_postgres else sql
        with self.connect() as conn:
            cur = conn.cursor()
            cur.execute(query, params)
            return [dict(r) for r in cur.fetchall()]

    def fetch_one(self, sql: str, params: tuple = ()) -> Optional[dict[str, Any]]:
        rows = self.fetch_all(sql, params)
        return rows[0] if rows else None

    def scalar(self, sql: str, params: tuple = ()) -> Any:
        row = self.fetch_one(sql, params)
        if not row:
            return None
        return next(iter(row.values()))

    # --- Audit & Job Locks ---
    def record_audit(
        self,
        category: str,
        message: str,
        status: str = "ok",
        operator: str = "system",
        extra_secrets: Optional[list[str]] = None,
    ) -> None:
        safe = redact_log_text(message, extra_secrets)
        log_id = f"aud-{int(time.time() * 1000)}-{uuid.uuid4().hex[:6]}"
        self.execute(
            "INSERT INTO audit_logs (id, category, message_redacted, status, operator, timestamp_epoch) VALUES (?, ?, ?, ?, ?, ?)",
            (log_id, category, safe, status, operator, int(time.time())),
        )

    def acquire_lock(self, lock_name: str, owner_id: str, ttl_seconds: int = 300) -> bool:
        now = int(time.time())
        expires = now + ttl_seconds
        existing = self.fetch_one("SELECT owner_id, expires_at_epoch FROM job_locks WHERE lock_name = ?", (lock_name,))
        if existing and existing["expires_at_epoch"] > now and existing["owner_id"] != owner_id:
            return False
        if existing:
            self.execute(
                "UPDATE job_locks SET owner_id = ?, acquired_at_epoch = ?, expires_at_epoch = ? WHERE lock_name = ?",
                (owner_id, now, expires, lock_name),
            )
        else:
            try:
                self.execute(
                    "INSERT INTO job_locks (lock_name, owner_id, acquired_at_epoch, expires_at_epoch) VALUES (?, ?, ?, ?)",
                    (lock_name, owner_id, now, expires),
                )
            except Exception:
                return False
        return True

    def release_lock(self, lock_name: str, owner_id: str) -> None:
        self.execute("DELETE FROM job_locks WHERE lock_name = ? AND owner_id = ?", (lock_name, owner_id))

    def record_job(
        self,
        job_type: str,
        status: str,
        summary: str = "",
        error_message: str = "",
        idempotency_key: Optional[str] = None,
        job_id: Optional[str] = None,
        attempt_count: int = 1,
        finished: bool = True,
    ) -> str:
        jid = job_id or f"job-{job_type}-{int(time.time() * 1000)}-{uuid.uuid4().hex[:5]}"
        now = int(time.time())
        safe_err = redact_log_text(error_message) if error_message else ""
        safe_sum = redact_log_text(summary) if summary else ""
        existing = self.fetch_one("SELECT job_id FROM background_jobs WHERE job_id = ?", (jid,))
        if existing:
            self.execute(
                "UPDATE background_jobs SET status = ?, attempt_count = ?, finished_at_epoch = ?, summary = ?, error_redacted = ? WHERE job_id = ?",
                (status, attempt_count, now if finished else None, safe_sum, safe_err, jid),
            )
        else:
            self.execute(
                "INSERT INTO background_jobs (job_id, job_type, idempotency_key, status, attempt_count, started_at_epoch, finished_at_epoch, summary, error_redacted) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (jid, job_type, idempotency_key, status, attempt_count, now, now if finished else None, safe_sum, safe_err),
            )
        return jid

    def get_truth_engine_counts(self) -> dict[str, int]:
        return {
            "raw_imported_records": int(self.scalar("SELECT COUNT(*) FROM raw_imports") or 0),
            "validated_canonical_records": int(
                self.scalar("SELECT COUNT(*) FROM canonical_matches WHERE validation_status = 'VALIDATED'") or 0
            ),
            "chronologically_eligible_training_records": int(
                self.scalar("SELECT COUNT(*) FROM canonical_matches WHERE chronology_status = 'TRAINING_ELIGIBLE'") or 0
            ),
            "statistically_usable_records": int(
                self.scalar("SELECT COUNT(*) FROM canonical_matches WHERE chronology_status = 'STATISTICALLY_USABLE'") or 0
            ),
            "imported_only_records": int(
                self.scalar("SELECT COUNT(*) FROM canonical_matches WHERE chronology_status = 'IMPORTED_ONLY'") or 0
            ),
            "prediction_records": int(self.scalar("SELECT COUNT(*) FROM predictions_vault") or 0),
            "settled_prediction_records": int(self.scalar("SELECT COUNT(*) FROM settlements") or 0),
            "pending_prediction_records": max(
                0,
                int(self.scalar("SELECT COUNT(*) FROM predictions_vault") or 0)
                - int(self.scalar("SELECT COUNT(*) FROM settlements") or 0),
            ),
            "countries_count": int(self.scalar("SELECT COUNT(*) FROM countries") or 0),
            "competitions_count": int(self.scalar("SELECT COUNT(*) FROM competitions") or 0),
            "teams_count": int(self.scalar("SELECT COUNT(*) FROM teams") or 0),
            "model_versions_count": int(self.scalar("SELECT COUNT(*) FROM model_versions") or 0),
            "experiment_runs_count": int(self.scalar("SELECT COUNT(*) FROM experiment_runs") or 0),
            "background_jobs_count": int(self.scalar("SELECT COUNT(*) FROM background_jobs") or 0),
        }

    def export_backup_snapshot(self) -> dict[str, Any]:
        """Exports non-secret operational records for backup verification."""
        return {
            "exported_at": _now_iso(),
            "engine": self.engine,
            "counts": self.get_truth_engine_counts(),
            "competitions": self.fetch_all("SELECT * FROM competitions"),
            "canonical_matches": self.fetch_all("SELECT * FROM canonical_matches"),
            "predictions_vault": self.fetch_all("SELECT * FROM predictions_vault"),
            "settlements": self.fetch_all("SELECT * FROM settlements"),
            "model_versions": self.fetch_all(
                "SELECT version_id, model_name, family, status, trained_flag, train_size, val_size, test_size, brier_score, log_loss, ece, accuracy, roi_pct, trained_at_epoch, notes FROM model_versions"
            ),
            "sportybet_bookings": self.list_sportybet_bookings(limit=100),
        }

    def upsert_country(self, name: str, code: str = "", flag_url: str = "") -> None:
        now = _now_iso()
        if self.is_postgres:
            self.execute(
                "INSERT INTO countries (name, code, flag_url, retrieved_at) VALUES (?, ?, ?, ?) "
                "ON CONFLICT (name) DO UPDATE SET code = EXCLUDED.code, flag_url = EXCLUDED.flag_url, retrieved_at = EXCLUDED.retrieved_at",
                (name, code, flag_url, now),
            )
        else:
            self.execute(
                "INSERT INTO countries (name, code, flag_url, retrieved_at) VALUES (?, ?, ?, ?) "
                "ON CONFLICT (name) DO UPDATE SET code = excluded.code, flag_url = excluded.flag_url, retrieved_at = excluded.retrieved_at",
                (name, code, flag_url, now),
            )

    def upsert_competition(
        self,
        comp_id: str,
        provider: str,
        provider_league_id: str,
        canonical_key: str,
        name: str,
        country: str,
        league_type: str = "League",
        season: str = "",
    ) -> None:
        now = _now_iso()
        if self.is_postgres:
            self.execute(
                "INSERT INTO competitions (id, provider, provider_league_id, canonical_key, name, country, league_type, season, retrieved_at) "
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) "
                "ON CONFLICT (provider, provider_league_id) DO UPDATE SET name = EXCLUDED.name, season = EXCLUDED.season, retrieved_at = EXCLUDED.retrieved_at",
                (comp_id, provider, provider_league_id, canonical_key, name, country, league_type, season, now),
            )
        else:
            self.execute(
                "INSERT INTO competitions (id, provider, provider_league_id, canonical_key, name, country, league_type, season, retrieved_at) "
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) "
                "ON CONFLICT (provider, provider_league_id) DO UPDATE SET name = excluded.name, season = excluded.season, retrieved_at = excluded.retrieved_at",
                (comp_id, provider, provider_league_id, canonical_key, name, country, league_type, season, now),
            )

    def upsert_team(
        self,
        team_id: str,
        provider: str,
        provider_team_id: str,
        name: str,
        code: str = "",
        country: str = "",
        venue_name: str = "",
    ) -> None:
        now = _now_iso()
        if self.is_postgres:
            self.execute(
                "INSERT INTO teams (id, provider, provider_team_id, name, code, country, venue_name, retrieved_at) "
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                "ON CONFLICT (provider, provider_team_id) DO UPDATE SET name = EXCLUDED.name, venue_name = EXCLUDED.venue_name, retrieved_at = EXCLUDED.retrieved_at",
                (team_id, provider, provider_team_id, name, code, country, venue_name, now),
            )
        else:
            self.execute(
                "INSERT INTO teams (id, provider, provider_team_id, name, code, country, venue_name, retrieved_at) "
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                "ON CONFLICT (provider, provider_team_id) DO UPDATE SET name = excluded.name, venue_name = excluded.venue_name, retrieved_at = excluded.retrieved_at",
                (team_id, provider, provider_team_id, name, code, country, venue_name, now),
            )


    def get_provider_credential(self, provider: str) -> Optional[dict[str, Any]]:
        return self.fetch_one("SELECT * FROM provider_credentials WHERE provider = ?", (provider,))

    def upsert_provider_credential(self, record: dict[str, Any]) -> None:
        conflict_clause = (
            "DO UPDATE SET ciphertext = EXCLUDED.ciphertext, masked_preview = EXCLUDED.masked_preview, "
            "storage_mode = EXCLUDED.storage_mode, last_success_iso = EXCLUDED.last_success_iso, "
            "last_failure_iso = EXCLUDED.last_failure_iso, last_error_redacted = EXCLUDED.last_error_redacted, "
            "subscription_plan = EXCLUDED.subscription_plan, rate_limit_remaining = EXCLUDED.rate_limit_remaining, "
            "rate_limit_limit = EXCLUDED.rate_limit_limit, updated_epoch = EXCLUDED.updated_epoch"
            if self.is_postgres
            else "DO UPDATE SET ciphertext = excluded.ciphertext, masked_preview = excluded.masked_preview, "
            "storage_mode = excluded.storage_mode, last_success_iso = excluded.last_success_iso, "
            "last_failure_iso = excluded.last_failure_iso, last_error_redacted = excluded.last_error_redacted, "
            "subscription_plan = excluded.subscription_plan, rate_limit_remaining = excluded.rate_limit_remaining, "
            "rate_limit_limit = excluded.rate_limit_limit, updated_epoch = excluded.updated_epoch"
        )
        self.execute(
            "INSERT INTO provider_credentials ("
            "provider, ciphertext, masked_preview, storage_mode, last_success_iso, last_failure_iso, "
            "last_error_redacted, subscription_plan, rate_limit_remaining, rate_limit_limit, updated_epoch"
            ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (provider) " + conflict_clause,
            (
                record["provider"],
                record.get("ciphertext"),
                record.get("masked_preview"),
                record.get("storage_mode") or "Not Configured",
                record.get("last_success_iso"),
                record.get("last_failure_iso"),
                record.get("last_error_redacted"),
                record.get("subscription_plan"),
                record.get("rate_limit_remaining"),
                record.get("rate_limit_limit"),
                int(record.get("updated_epoch") or time.time()),
            ),
        )

    def delete_provider_credential(self, provider: str) -> bool:
        existing = self.get_provider_credential(provider)
        if not existing:
            return False
        self.execute("DELETE FROM provider_credentials WHERE provider = ?", (provider,))
        return True

    def list_enabled_competitions(self) -> list[dict[str, Any]]:
        return self.fetch_all(
            f"SELECT * FROM competitions WHERE sync_enabled = {self.bool_literal(True)}"
        )

    def insert_sportybet_booking(self, record: dict[str, Any]) -> None:
        self.execute(
            "INSERT INTO sportybet_bookings ("
            "id, share_code, share_url, deadline_epoch, selections_count, combined_odds, "
            "selections_json, outcomes_json, unavailable_json, status, idempotency_key, created_at_epoch"
            ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (
                record["id"],
                record["share_code"],
                record["share_url"],
                record.get("deadline_epoch"),
                int(record["selections_count"]),
                float(record["combined_odds"]),
                record["selections_json"],
                record["outcomes_json"],
                record.get("unavailable_json") or "[]",
                record["status"],
                record.get("idempotency_key"),
                int(record.get("created_at_epoch") or time.time()),
            ),
        )

    def get_sportybet_booking_by_idempotency_key(self, key: str) -> Optional[dict[str, Any]]:
        return self.fetch_one("SELECT * FROM sportybet_bookings WHERE idempotency_key = ?", (key,))

    def get_sportybet_booking_by_code(self, share_code: str) -> Optional[dict[str, Any]]:
        return self.fetch_one("SELECT * FROM sportybet_bookings WHERE share_code = ? ORDER BY created_at_epoch DESC LIMIT 1", (share_code,))

    def list_sportybet_bookings(self, limit: int = 50) -> list[dict[str, Any]]:
        return self.fetch_all("SELECT * FROM sportybet_bookings ORDER BY created_at_epoch DESC LIMIT ?", (limit,))


def safe_json_dumps(data: Any) -> str:
    return json.dumps(data, ensure_ascii=False, sort_keys=True)
