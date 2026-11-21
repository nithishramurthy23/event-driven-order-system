-- Inventory service tables. (V1 is the shared outbox/inbox tables.)

CREATE TABLE inventory_items (
    sku        VARCHAR(50)  PRIMARY KEY,
    name       VARCHAR(200) NOT NULL,
    available  INT          NOT NULL CHECK (available >= 0),
    reserved   INT          NOT NULL DEFAULT 0 CHECK (reserved >= 0),
    version    BIGINT       NOT NULL DEFAULT 0
);

CREATE TABLE reservations (
    id          UUID PRIMARY KEY,
    order_id    UUID        NOT NULL,
    sku         VARCHAR(50) NOT NULL REFERENCES inventory_items (sku),
    quantity    INT         NOT NULL CHECK (quantity > 0),
    status      VARCHAR(20) NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL,
    updated_at  TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_reservations_order ON reservations (order_id);
