-- OMEGAPLUS HYBRID — Migration 001: Complete Backend Persistence Schema (PostgreSQL 16)
-- All secrets are stored ONLY as Fernet ciphertext inside provider_credentials.
-- predictions_vault is append-only: original prediction fields are never overwritten after creation.

CREATE TABLE IF NOT EXISTS schema_migrations (
    version TEXT PRIMARY KEY,
    applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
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
    updated_epoch BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS countries (
    name TEXT PRIMARY KEY,
    code TEXT DEFAULT '',
    flag_url TEXT DEFAULT '',
    retrieved_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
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
    sync_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    retrieved_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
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
    retrieved_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (provider, provider_team_id)
);

CREATE TABLE IF NOT EXISTS raw_imports (
    id TEXT PRIMARY KEY,
    source_provider TEXT NOT NULL,
    source_record_id TEXT NOT NULL,
    source_version TEXT DEFAULT '1.0',
    payload_json TEXT NOT NULL,
    sha256_hash TEXT NOT NULL,
    retrieved_timestamp TIMESTAMPTZ NOT NULL,
    source_observation_timestamp TEXT,
    validation_status TEXT NOT NULL DEFAULT 'RAW',
    validation_errors TEXT DEFAULT '',
    UNIQUE (source_provider, source_record_id)
);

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
    kickoff_epoch BIGINT,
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
    odds_home DOUBLE PRECISION,
    odds_draw DOUBLE PRECISION,
    odds_away DOUBLE PRECISION,
    source_observation_timestamp TEXT,
    result_availability_timestamp TEXT,
    retrieved_timestamp TEXT NOT NULL,
    validation_status TEXT NOT NULL,
    chronology_status TEXT NOT NULL,
    data_provenance TEXT NOT NULL,
    UNIQUE (provider, provider_match_id)
);

CREATE INDEX IF NOT EXISTS idx_canonical_fingerprint ON canonical_matches(fingerprint);
CREATE INDEX IF NOT EXISTS idx_canonical_chronology ON canonical_matches(chronology_status, kickoff_epoch);
CREATE INDEX IF NOT EXISTS idx_canonical_comp_season ON canonical_matches(competition, season);

CREATE TABLE IF NOT EXISTS predictions_vault (
    id TEXT PRIMARY KEY,
    fixture_id TEXT NOT NULL,
    competition TEXT NOT NULL,
    home_team TEXT NOT NULL,
    away_team TEXT NOT NULL,
    kickoff_timestamp TEXT,
    market TEXT NOT NULL,
    selection TEXT NOT NULL,
    probability DOUBLE PRECISION NOT NULL,
    implied_fair_odds DOUBLE PRECISION,
    bookmaker_odds DOUBLE PRECISION,
    model_id TEXT NOT NULL,
    model_version TEXT NOT NULL,
    data_provenance TEXT NOT NULL,
    analysis_timestamp TEXT NOT NULL,
    confidence_level TEXT NOT NULL,
    data_limitations TEXT DEFAULT '',
    training_eligible BOOLEAN NOT NULL DEFAULT FALSE,
    UNIQUE (fixture_id, market, selection, model_id, model_version)
);

CREATE INDEX IF NOT EXISTS idx_pred_fixture ON predictions_vault(fixture_id);
CREATE INDEX IF NOT EXISTS idx_pred_comp_market ON predictions_vault(competition, market);
CREATE INDEX IF NOT EXISTS idx_pred_analysis_ts ON predictions_vault(analysis_timestamp);

CREATE TABLE IF NOT EXISTS settlements (
    prediction_id TEXT PRIMARY KEY REFERENCES predictions_vault(id),
    fixture_id TEXT NOT NULL,
    settlement_status TEXT NOT NULL,
    actual_outcome TEXT NOT NULL,
    actual_score TEXT,
    settled_at TEXT NOT NULL,
    settlement_source TEXT NOT NULL,
    payout_roi_unit DOUBLE PRECISION
);

CREATE INDEX IF NOT EXISTS idx_settlements_status ON settlements(settlement_status);

CREATE TABLE IF NOT EXISTS model_versions (
    version_id TEXT PRIMARY KEY,
    model_name TEXT NOT NULL,
    family TEXT NOT NULL,
    status TEXT NOT NULL,
    trained_flag BOOLEAN NOT NULL DEFAULT FALSE,
    train_size INTEGER NOT NULL DEFAULT 0,
    val_size INTEGER NOT NULL DEFAULT 0,
    test_size INTEGER NOT NULL DEFAULT 0,
    brier_score DOUBLE PRECISION,
    log_loss DOUBLE PRECISION,
    ece DOUBLE PRECISION,
    accuracy DOUBLE PRECISION,
    roi_pct DOUBLE PRECISION,
    artifact_json TEXT,
    trained_at_epoch BIGINT,
    notes TEXT DEFAULT ''
);

CREATE TABLE IF NOT EXISTS experiment_runs (
    run_id TEXT PRIMARY KEY,
    model_name TEXT NOT NULL,
    family TEXT NOT NULL,
    dataset_size INTEGER NOT NULL,
    walk_forward_folds INTEGER NOT NULL DEFAULT 0,
    brier_score DOUBLE PRECISION,
    log_loss DOUBLE PRECISION,
    ece DOUBLE PRECISION,
    roi_pct DOUBLE PRECISION,
    promoted BOOLEAN NOT NULL DEFAULT FALSE,
    notes TEXT DEFAULT '',
    created_at_epoch BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS background_jobs (
    job_id TEXT PRIMARY KEY,
    job_type TEXT NOT NULL,
    idempotency_key TEXT,
    status TEXT NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 1,
    started_at_epoch BIGINT NOT NULL,
    finished_at_epoch BIGINT,
    summary TEXT DEFAULT '',
    error_redacted TEXT DEFAULT ''
);

CREATE INDEX IF NOT EXISTS idx_jobs_type_status ON background_jobs(job_type, status);

CREATE TABLE IF NOT EXISTS job_locks (
    lock_name TEXT PRIMARY KEY,
    owner_id TEXT NOT NULL,
    acquired_at_epoch BIGINT NOT NULL,
    expires_at_epoch BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS audit_logs (
    id TEXT PRIMARY KEY,
    category TEXT NOT NULL,
    message_redacted TEXT NOT NULL,
    status TEXT NOT NULL,
    operator TEXT NOT NULL DEFAULT 'system',
    timestamp_epoch BIGINT NOT NULL
 );

-- Repair older/partial audit_logs schemas before creating the timestamp index.
ALTER TABLE audit_logs ADD COLUMN IF NOT EXISTS timestamp_epoch BIGINT NOT NULL DEFAULT 0;

CREATE INDEX IF NOT EXISTS idx_audit_ts ON audit_logs(timestamp_epoch DESC);
