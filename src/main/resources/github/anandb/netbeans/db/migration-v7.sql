-- Version 6 model lists predate last_seen; stamp existing rows with the upgrade
-- time so a model the harness stops reporting is retained for one hour.

ALTER TABLE IF EXISTS harness_model ADD COLUMN IF NOT EXISTS last_seen BIGINT;
UPDATE harness_model SET last_seen = DATEDIFF('MILLISECOND',
    TIMESTAMP '1970-01-01 00:00:00', CURRENT_TIMESTAMP) WHERE last_seen IS NULL;
ALTER TABLE IF EXISTS harness_model ALTER COLUMN last_seen SET NOT NULL;
