-- Order service tables. (V1 is the shared outbox/inbox tables, see shared-messaging.)

CREATE TABLE orders (
    id               UUID PRIMARY KEY,
    customer_id      VARCHAR(100)   NOT NULL,
    status           VARCHAR(30)    NOT NULL,
    total_amount     NUMERIC(12, 2) NOT NULL,
    failure_reason   VARCHAR(500),
    -- UNIQUE is what makes idempotency safe under concurrency.
    -- Two requests with the same key can race, but only one INSERT can win.
    idempotency_key  VARCHAR(100)   NOT NULL UNIQUE,
    request_hash     VARCHAR(64)    NOT NULL,
    created_at       TIMESTAMPTZ    NOT NULL,
    updated_at       TIMESTAMPTZ    NOT NULL,
    version          BIGINT         NOT NULL
);

CREATE TABLE order_items (
    order_id    UUID           NOT NULL REFERENCES orders (id),
    sku         VARCHAR(50)    NOT NULL,
    quantity    INT            NOT NULL CHECK (quantity > 0),
    unit_price  NUMERIC(12, 2) NOT NULL
);

CREATE INDEX idx_order_items_order_id ON order_items (order_id);
CREATE INDEX idx_orders_customer ON orders (customer_id);
