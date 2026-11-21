-- Tables every service needs for reliable messaging.
-- This file lives in the shared library and each service tells Flyway to
-- load both "db/messaging" (this) and "db/migration" (its own tables).
-- That's why service migrations start at V2.

-- Outbox: messages waiting to be published to Kafka.
CREATE TABLE outbox_messages (
    id            UUID PRIMARY KEY,
    aggregate_id  VARCHAR(100)  NOT NULL,
    topic         VARCHAR(200)  NOT NULL,
    message_type  VARCHAR(200)  NOT NULL,
    payload       TEXT          NOT NULL,
    created_at    TIMESTAMPTZ   NOT NULL,
    published_at  TIMESTAMPTZ,
    attempts      INT           NOT NULL DEFAULT 0,
    last_error    VARCHAR(1000)
);

-- Partial index: the publisher only ever looks at unpublished rows,
-- so index just those. Stays tiny even if the table has millions of sent rows.
CREATE INDEX idx_outbox_unpublished ON outbox_messages (created_at) WHERE published_at IS NULL;

-- Inbox: ids of messages we've already handled, for de-duplication.
CREATE TABLE processed_messages (
    message_id    VARCHAR(100) PRIMARY KEY,
    processed_at  TIMESTAMPTZ  NOT NULL
);
