-- Version 7 tool rows were turn aggregates; add the per-execution columns with
-- defaults so legacy rows keep summing correctly through call_count.

ALTER TABLE IF EXISTS tool_call_usage ADD COLUMN IF NOT EXISTS duration_ms BIGINT DEFAULT 0 NOT NULL;
ALTER TABLE IF EXISTS tool_call_usage ADD COLUMN IF NOT EXISTS status VARCHAR(16) DEFAULT 'ok' NOT NULL;
