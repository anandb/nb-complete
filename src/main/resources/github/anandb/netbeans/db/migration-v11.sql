-- Version 10 prompt_usage rows carry only token counts; add per-turn cost_amount
-- (nullable) so harnesses like Grok that report cost per turn instead of usage_update
-- contribute to total and grouped cost. Existing rows stay NULL (treated as 0).

ALTER TABLE IF EXISTS prompt_usage ADD COLUMN IF NOT EXISTS cost_amount NUMERIC(20,6);
