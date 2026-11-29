-- Preserve every existing balance/reservation, including exhausted and withdrawn accounts.
-- free_limit records the original grant policy, not the remaining balance.
ALTER TABLE usage_allowances ADD COLUMN alimtalk_free_limit INTEGER NOT NULL DEFAULT 30;
ALTER TABLE usage_allowances ALTER COLUMN alimtalk_free_limit SET DEFAULT 0;
ALTER TABLE usage_allowances ALTER COLUMN alimtalk_remaining SET DEFAULT 0;
ALTER TABLE usage_allowances ADD CONSTRAINT usage_alimtalk_grant_bounds
    CHECK (alimtalk_free_limit IN (0, 30)
        AND alimtalk_remaining + alimtalk_reserved <= alimtalk_free_limit);

ALTER TABLE usage_allowances DROP COLUMN contract_refill_month;
