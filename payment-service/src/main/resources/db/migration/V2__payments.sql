-- Payment service tables. (V1 is the shared outbox/inbox tables.)

CREATE TABLE payments (
    id                  UUID PRIMARY KEY,
    -- UNIQUE: the database itself guarantees we never store two payments for one order
    order_id            UUID           NOT NULL UNIQUE,
    customer_id         VARCHAR(100)   NOT NULL,
    amount              NUMERIC(12, 2) NOT NULL,
    status              VARCHAR(20)    NOT NULL,
    provider_reference  VARCHAR(100),
    failure_reason      VARCHAR(500),
    created_at          TIMESTAMPTZ    NOT NULL
);
