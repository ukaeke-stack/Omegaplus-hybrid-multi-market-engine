CREATE TABLE IF NOT EXISTS raw_import_events (
    id TEXT PRIMARY KEY,
    source_provider TEXT NOT NULL,
    source_record_id TEXT NOT NULL,
    source_version TEXT DEFAULT '1.0',
    payload_json TEXT NOT NULL,
    sha256_hash TEXT NOT NULL,
    retrieved_timestamp TIMESTAMPTZ NOT NULL,
    source_observation_timestamp TEXT,
    result_availability_timestamp TEXT,
    validation_status TEXT NOT NULL DEFAULT 'RAW',
    validation_errors TEXT DEFAULT '',
    trusted_server_observation BOOLEAN NOT NULL DEFAULT FALSE,
    UNIQUE (source_provider, source_record_id, sha256_hash)
);

CREATE INDEX IF NOT EXISTS idx_raw_import_events_record
    ON raw_import_events(source_provider, source_record_id, retrieved_timestamp);

-- Older releases used weaker timestamp-presence checks. None of those rows
-- can retain training eligibility without independently evidenced chronology.
UPDATE canonical_matches
SET chronology_status = 'STATISTICALLY_USABLE'
WHERE chronology_status = 'TRAINING_ELIGIBLE';

-- Preserve the first-seen legacy payload as an untrusted event. Historical
-- result-availability evidence cannot be reconstructed from raw_imports.
INSERT INTO raw_import_events (
    id, source_provider, source_record_id, source_version, payload_json,
    sha256_hash, retrieved_timestamp, source_observation_timestamp,
    result_availability_timestamp, validation_status, validation_errors,
    trusted_server_observation
)
SELECT
    'legacy-' || id, source_provider, source_record_id, source_version,
    payload_json, sha256_hash, retrieved_timestamp, source_observation_timestamp,
    NULL, validation_status, validation_errors, FALSE
FROM raw_imports
WHERE TRUE
ON CONFLICT (source_provider, source_record_id, sha256_hash) DO NOTHING;
