-- V486: uncovering the coals (#991).
--
-- "Unbank the fire" banked the fire again: the classifier found "bank" inside "unbank", and "uncover the
-- coals" contains "cover the coals". Nothing could undo a banking except putting wood on. UNBANK_FIRE is the
-- new Java intent that answers it, and FireService.unbank is the act.
--
-- 1. open_burn_ratio: what one banked fuel-minute is worth as open flame.
--    Banking adds minutes without adding wood. It stretches the wood already there, so the minutes are
--    ember-minutes. bank() records the stretch here and unbank() reverses it, so raking the ash on and off
--    again can never turn a 45-minute fire into nine hours of open flame. 1 means "not stretched", which is
--    every unbanked fire, so existing rows need nothing more than the default.
ALTER TABLE fire_state ADD COLUMN IF NOT EXISTS open_burn_ratio NUMERIC(10,8) NOT NULL DEFAULT 1;
ALTER TABLE fire_state DROP CONSTRAINT IF EXISTS fire_state_open_burn_ratio_check;
ALTER TABLE fire_state ADD CONSTRAINT fire_state_open_burn_ratio_check CHECK (open_burn_ratio >= 0 AND open_burn_ratio <= 1);

-- 2. The act's card. It is the hearth's own kind of work, priced like the fire acts beside it: a minute or
--    two with a stick, no footprint of its own, and the same FIRECRAFT that banking builds.
INSERT INTO activity_impact (intent_key, footprint_kind, footprint_amount, drifts, only_with_fire,
                             labor_energy, labor_hygiene, capability_domain, duration_minutes, skill_key, notes)
SELECT 'UNBANK_FIRE', footprint_kind, footprint_amount, drifts, only_with_fire,
       labor_energy, labor_hygiene, capability_domain, 5, skill_key, notes
  FROM activity_impact WHERE intent_key = 'BANK_FIRE'
ON CONFLICT (intent_key) DO NOTHING;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM activity_impact WHERE intent_key='UNBANK_FIRE' AND labor_energy > 0 AND duration_minutes > 0)
    THEN RAISE EXCEPTION 'V486: UNBANK_FIRE has no card, or its card costs nothing'; END IF;
END $$;
