-- Some products to play with. The keyboard has zero stock on purpose,
-- so you can see the "stock rejected" path without any setup.
INSERT INTO inventory_items (sku, name, available) VALUES
    ('LAPTOP-001',    'Laptop 14 inch',       10),
    ('PHONE-001',     'Android phone',        25),
    ('HEADPHONES-001','Wireless headphones',  50),
    ('MONITOR-001',   '27 inch monitor',       5),
    ('KEYBOARD-001',  'Mechanical keyboard',   0);
