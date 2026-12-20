-- Version 2 rows are valid but stored cost_amount as DOUBLE; widen it to
-- NUMERIC(20,6) so summed per-row deltas do not accumulate floating-point error.

ALTER TABLE usage_update ALTER COLUMN cost_amount NUMERIC(20,6);
