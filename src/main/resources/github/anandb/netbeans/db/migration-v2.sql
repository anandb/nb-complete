-- Version 1 rows counted replayed history and stored gross costs; they cannot
-- be repaired, so the capture tables are dropped once and recreated by schema.sql.

DROP TABLE IF EXISTS usage_update;
DROP TABLE IF EXISTS prompt_usage;
DROP TABLE IF EXISTS message_event;
DROP TABLE IF EXISTS tool_call_usage;
DROP TABLE IF EXISTS message_usage;
