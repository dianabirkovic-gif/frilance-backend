-- The order of the blocks on «Огляд», set once by each person (Diana, Dec 24). Null: the default order.
ALTER TABLE user_account ADD COLUMN dashboard_order VARCHAR(300);
