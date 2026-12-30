-- OMEGAPLUS HYBRID — Migration 002: Genuine SportyBet Nigeria Share Booking Persistence (PostgreSQL 16)
-- Non-staking slip sharing audit trail (no account credentials, passwords, or wagers stored).

CREATE TABLE IF NOT EXISTS sportybet_bookings (
    id TEXT PRIMARY KEY,
    share_code TEXT NOT NULL,
    share_url TEXT NOT NULL,
    deadline_epoch BIGINT,
    selections_count INTEGER NOT NULL,
    combined_odds DOUBLE PRECISION NOT NULL,
    selections_json TEXT NOT NULL,
    outcomes_json TEXT NOT NULL,
    unavailable_json TEXT DEFAULT '[]',
    status TEXT NOT NULL,
    idempotency_key TEXT UNIQUE,
    created_at_epoch BIGINT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_sportybet_code ON sportybet_bookings(share_code);
CREATE INDEX IF NOT EXISTS idx_sportybet_created ON sportybet_bookings(created_at_epoch DESC);
