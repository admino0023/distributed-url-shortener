-- ============================================================================
-- V1__init_schema.sql
-- Core schema for the Distributed URL Shortener.
--
-- Design notes:
--  * Primary keys are BIGINT populated by an application-level Snowflake ID
--    generator (not SERIAL/IDENTITY). This lets any stateless node mint
--    globally-unique, roughly time-sortable IDs without a DB round trip
--    or a central sequence becoming a bottleneck at write scale.
--  * short_code has a UNIQUE index - it is the lookup key on the hottest
--    path in the system (GET /{code}), so it must be indexed and small.
--  * click_count is denormalized onto short_url so the dashboard's
--    "list my URLs with stats" query is a single indexed lookup instead
--    of an aggregate over click_event at read time.
--  * click_event is intentionally append-only / wide, and indexed by
--    (short_url_id, clicked_at) for time-range analytics queries. At real
--    scale this table is a candidate for range-partitioning by clicked_at.
-- ============================================================================

CREATE TABLE users (
    id              BIGINT PRIMARY KEY,
    username        VARCHAR(50)  NOT NULL,
    email           VARCHAR(255) NOT NULL,
    password_hash   VARCHAR(255) NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    enabled         BOOLEAN      NOT NULL DEFAULT true
);

CREATE UNIQUE INDEX uq_users_username ON users (LOWER(username));
CREATE UNIQUE INDEX uq_users_email    ON users (LOWER(email));

CREATE TABLE short_url (
    id              BIGINT PRIMARY KEY,
    short_code      VARCHAR(20)  NOT NULL,
    long_url        TEXT         NOT NULL,
    user_id         BIGINT       NULL REFERENCES users(id) ON DELETE CASCADE,
    is_custom_alias BOOLEAN      NOT NULL DEFAULT false,
    click_count     BIGINT       NOT NULL DEFAULT 0,
    is_active       BOOLEAN      NOT NULL DEFAULT true,
    expires_at      TIMESTAMPTZ  NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),

    -- Idempotency: a request hash lets us dedupe retried "create URL"
    -- calls (e.g. client retries after a timeout) without creating dupes.
    idempotency_key VARCHAR(64)  NULL,

    -- Optimistic locking - protects concurrent click_count updates /
    -- concurrent edits to the same row from different nodes.
    version         BIGINT       NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX uq_short_url_code ON short_url (short_code);
CREATE INDEX idx_short_url_user_id    ON short_url (user_id);
CREATE INDEX idx_short_url_created_at ON short_url (created_at DESC);
CREATE UNIQUE INDEX uq_short_url_idempotency
    ON short_url (user_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE TABLE click_event (
    id              BIGINT PRIMARY KEY,
    short_url_id    BIGINT       NOT NULL REFERENCES short_url(id) ON DELETE CASCADE,
    clicked_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    visitor_hash    VARCHAR(64)  NOT NULL,   -- salted hash of IP+UA, never raw IP (PII)
    browser         VARCHAR(50)  NULL,
    os              VARCHAR(50)  NULL,
    device          VARCHAR(50)  NULL,
    country         VARCHAR(2)   NULL,       -- ISO 3166-1 alpha-2, from mock GeoIP
    referrer        VARCHAR(512) NULL
);

CREATE INDEX idx_click_event_short_url_time ON click_event (short_url_id, clicked_at DESC);
CREATE INDEX idx_click_event_visitor        ON click_event (short_url_id, visitor_hash);

COMMENT ON TABLE  short_url IS 'A shortened URL mapping. short_code is the hot lookup key for redirects.';
COMMENT ON COLUMN short_url.click_count IS 'Denormalized counter, incremented async after redirect for fast dashboard reads.';
COMMENT ON TABLE  click_event IS 'Append-only analytics event log, one row per redirect. Partition candidate at scale.';
