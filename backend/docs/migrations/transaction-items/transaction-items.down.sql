-- Rollback removes stored item snapshots from the isolated QA schema.
DROP TABLE transaction_items;
ALTER TABLE transactions
    DROP KEY uq_transaction_item_owner,
    DROP COLUMN subtotal_amount,
    DROP COLUMN discount_amount,
    DROP COLUMN tax_amount,
    DROP COLUMN vat_mode;
