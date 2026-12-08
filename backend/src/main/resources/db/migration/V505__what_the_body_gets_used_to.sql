-- =====================================================================================================
-- #951 — A BODY THAT HAS WINTERED IS NOT THE BODY THAT ARRIVED.
--
-- Temperature already answers to weather, clothing, shelter, fire, food and energy. What it never answered
-- to is TIME: a Chronicle who had lived out three months of frost felt the cold exactly as they had on
-- their first morning. Nothing about them had changed, because there was nothing to change.
--
-- TWO NUMBERS, KEPT APART, because they are two adaptations and a body can have one without the other.
-- Cold acclimation is a better defence of the set point -- more heat made, and made sooner. Heat
-- acclimation is sweating that starts earlier and runs further. A summer on the shore does nothing for a
-- winter on the mountain.
--
-- THEY GO ON chronicle_capability_adaptation AND IN metric_subject, which is not bookkeeping tidiness:
-- that pair already does four of the things this ticket asks for, and doing them again here would be
-- doing them differently.
--
--   hidden = TRUE          #951: "keep the metrics out of the Body HUD"
--   felt_step              #951: "narrate meaningful felt improvements or declines" -- whatIsFelt()
--                          already says when a hidden number has moved far enough to notice
--   slips_per_idle_week    #951: "weakening from prolonged absence of exposure" -- CausalMetricService
--                          already slips every metric that declares a rate
--   the causal ledger      #951: "record contributing exposures, recovery context, source actions, and
--                          changes" -- every move through metrics.move() lands with its cause (#953)
--
-- So what is actually written in Java is only the two things nothing else could know: what counts as
-- exposure worth adapting to, and what the adaptation then does.
--
-- SLIPPING SLOWER THAN STRENGTH, at 0.008 a week against load_conditioning's 0.010. Conditioning is the
-- first thing to go when a body stops working; what it has got used to goes more slowly than that, but it
-- does go -- a winter's hardening is spent by the following summer and has to be earned again.
-- =====================================================================================================

ALTER TABLE chronicle_capability_adaptation
    ADD COLUMN cold_acclimation REAL NOT NULL DEFAULT 0 CHECK (cold_acclimation BETWEEN 0 AND 1),
    ADD COLUMN heat_acclimation REAL NOT NULL DEFAULT 0 CHECK (heat_acclimation BETWEEN 0 AND 1);

COMMENT ON COLUMN chronicle_capability_adaptation.cold_acclimation IS
    'What the body has got used to in the cold, 0..1 (#951). Raises the heat it can make against a drain, '
    'so a hardened body holds its set point in air that would have taken ground off it. Never immunity: '
    'the ceiling is bounded and severe cold still kills.';
COMMENT ON COLUMN chronicle_capability_adaptation.heat_acclimation IS
    'What the body has got used to in the heat, 0..1 (#951). Sweating that starts earlier and runs '
    'further. Bounded the same way, and heatstroke is still heatstroke.';

INSERT INTO metric_subject (metric_key, display_name, source_table, source_column, felt_step, slips_per_idle_week, notes) VALUES
 ('COLD_ACCLIMATION', 'how hard the cold is on you', 'chronicle_capability_adaptation', 'cold_acclimation', 0.05, 0.008,
  'Built by hours spent genuinely cold and come through -- not by being frozen, which teaches a body '
  || 'nothing it survives to use. Slips away over a season indoors or in a kind climate.'),
 ('HEAT_ACCLIMATION', 'how hard the heat is on you', 'chronicle_capability_adaptation', 'heat_acclimation', 0.05, 0.008,
  'Built by hours spent genuinely hot and come through. Sweating earlier and longer is the body''s own '
  || 'answer to heat, and it is learned and then forgotten like any other.');

-- The pair must be readable as metrics or none of the four behaviours above happen, and the failure would
-- be silent: a column that grows and is never felt, never slips and never appears on the ledger. Held
-- here rather than hoped for, because that is exactly the shape of defect this project keeps finding.
DO $$
DECLARE missing TEXT;
BEGIN
    SELECT string_agg(c, ', ') INTO missing FROM unnest(ARRAY['cold_acclimation','heat_acclimation']) AS c
     WHERE NOT EXISTS (SELECT 1 FROM metric_subject m
                        WHERE m.source_table = 'chronicle_capability_adaptation' AND m.source_column = c);
    IF missing IS NOT NULL THEN
        RAISE EXCEPTION 'V505: these adaptation columns are not tracked metrics and would grow unseen: %', missing;
    END IF;
END $$;
