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
