-- SS-05B Phase 1, isolated QA only until approved for deployment.
ALTER TABLE transactions
    ADD UNIQUE KEY uq_transaction_item_owner (transaction_id, user_id),
    ADD COLUMN subtotal_amount DECIMAL(15,2) NULL CHECK (subtotal_amount >= 0),
    ADD COLUMN discount_amount DECIMAL(15,2) NULL CHECK (discount_amount >= 0),
    ADD COLUMN tax_amount DECIMAL(15,2) NULL CHECK (tax_amount >= 0),
    ADD COLUMN vat_mode ENUM('NONE','INCLUSIVE','EXCLUSIVE','UNKNOWN') NULL;

CREATE TABLE transaction_items (
    transaction_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    line_index INT NOT NULL CHECK (line_index >= 0),
    item_name VARCHAR(180) NOT NULL,
    unit VARCHAR(20) NULL,
    quantity DECIMAL(12,3) NULL CHECK (quantity > 0),
    unit_price DECIMAL(15,2) NULL CHECK (unit_price >= 0),
    discount_amount DECIMAL(15,2) NULL CHECK (discount_amount >= 0),
    line_total DECIMAL(15,2) NULL CHECK (line_total >= 0),
    PRIMARY KEY (transaction_id, user_id, line_index),
    CONSTRAINT fk_transaction_item_owner FOREIGN KEY (transaction_id, user_id)
        REFERENCES transactions (transaction_id, user_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
