CREATE TABLE IF NOT EXISTS ivr_session (
    session_id              TEXT PRIMARY KEY,
    brand_id                TEXT NOT NULL,
    caller_id               TEXT NOT NULL,
    current_level           TEXT NOT NULL DEFAULT 'NONE',
    target_level            TEXT NOT NULL,
    status                  TEXT NOT NULL DEFAULT 'COLLECTING',
    phase                   TEXT NOT NULL DEFAULT 'AUTHENTICATING',
    collected_tokens        TEXT,
    validated_tokens        TEXT,
    attempt_counts          TEXT,
    active_path_index       TEXT,
    candidate_parties       TEXT,
    matched_party           TEXT,
    customer_preferences    TEXT,
    risk_profile            TEXT,
    disambiguation_attempt  INTEGER DEFAULT 0,
    version                 INTEGER NOT NULL DEFAULT 0,
    transferred_from        TEXT,
    locked_until            TEXT,
    created_at              TEXT NOT NULL,
    last_activity_at        TEXT NOT NULL
);

-- Legacy migrations for databases created before these columns existed.
-- SQLite's ALTER TABLE ADD COLUMN silently fails when the column already
-- exists in some versions, but throws "duplicate column name" in others.
-- Safe-run each migration with a try/catch or run these only once manually.
-- Migration: add locked_until if upgrading from older schema
-- ALTER TABLE ivr_session ADD COLUMN locked_until TEXT;

-- Migration: add transferred_from for call transfer support
-- ALTER TABLE ivr_session ADD COLUMN transferred_from TEXT;

-- Migration: add phase, candidate_parties, matched_party, customer_preferences for disambiguation + preferences
-- ALTER TABLE ivr_session ADD COLUMN phase TEXT;
-- ALTER TABLE ivr_session ADD COLUMN candidate_parties TEXT;
-- ALTER TABLE ivr_session ADD COLUMN matched_party TEXT;
-- ALTER TABLE ivr_session ADD COLUMN customer_preferences TEXT;
-- ALTER TABLE ivr_session ADD COLUMN disambiguation_attempt INTEGER DEFAULT 0;
-- ALTER TABLE ivr_session ADD COLUMN version INTEGER NOT NULL DEFAULT 0;

-- Migration: add risk_profile for risk policies (resolved risk signals per session).
-- This one runs on every startup: DatabaseConfig uses continueOnError, so the
-- "duplicate column name" error on fresh databases (which get the column above)
-- is logged and ignored, while pre-existing databases get the column added.
ALTER TABLE ivr_session ADD COLUMN risk_profile TEXT;

ALTER TABLE ivr_session ADD COLUMN policy_snapshot TEXT;

CREATE TABLE IF NOT EXISTS policy_workspace (
    brand_id TEXT PRIMARY KEY,
    revision INTEGER NOT NULL,
    document TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS studio_user (
    email TEXT PRIMARY KEY, name TEXT NOT NULL, department TEXT NOT NULL,
    role TEXT NOT NULL, status TEXT NOT NULL, brands TEXT NOT NULL, reason TEXT,
    delegate INTEGER NOT NULL DEFAULT 0, decision TEXT, password_hash TEXT NOT NULL,
    verification_hash TEXT, expires INTEGER, failures INTEGER DEFAULT 0, retry_after INTEGER DEFAULT 0,
    generation INTEGER NOT NULL DEFAULT 1
);
CREATE TABLE IF NOT EXISTS studio_request (
    id TEXT PRIMARY KEY, brand TEXT NOT NULL, revision INTEGER NOT NULL, document TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS studio_request_brand ON studio_request(brand);
CREATE TABLE IF NOT EXISTS studio_event (
    id INTEGER PRIMARY KEY AUTOINCREMENT, occurred TEXT NOT NULL, actor TEXT NOT NULL,
    role TEXT NOT NULL, action TEXT NOT NULL, brand TEXT, request_id TEXT,
    revision INTEGER, note TEXT, snapshot TEXT
);
CREATE INDEX IF NOT EXISTS studio_event_request ON studio_event(request_id,id);
CREATE TABLE IF NOT EXISTS studio_notice (
    event_id INTEGER NOT NULL, email TEXT NOT NULL, seen INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (email, event_id)
);
CREATE TABLE IF NOT EXISTS studio_seen (
    request_id TEXT NOT NULL, email TEXT NOT NULL, revision INTEGER NOT NULL,
    PRIMARY KEY (request_id, email)
);
