-- #1160 — the card for the fishing-water reading.
--
-- Chronicle 60, choosing a site at a spring outflow before spending materials, said
--   inspect the spring outflow for fish and a shallow flowing channel where a fish trap could be set
-- and was told "There is nothing of yours standing here to check": CHECK_TRAP, for a trap they never claimed to
-- own. Without the trap clause the same look went to FISH, and fished. JUDGE_FISHING_WATER answers what was asked
-- from fishing's own readers (what the water holds, how it runs, whether it is fished out, what stands in it).
--
-- EVERY NEW INTENT NEEDS A CARD. Studying a stretch of water a while is attention and a few minutes, the size of
-- JUDGE_CAMP_GROUND, and like every reading it marks nothing and takes nothing.

INSERT INTO activity_impact (intent_key, footprint_kind, footprint_amount, drifts, only_with_fire,
                             labor_energy, labor_hygiene, capability_domain, duration_minutes, skill_key, notes)
VALUES ('JUDGE_FISHING_WATER', NULL, 0, FALSE, FALSE, 1, 0, 'ATTENTION', 5, 'OBSERVATION',
        'Perception alters nothing it touches. Studying water for whether a fish trap would answer there — what it '
        || 'holds, how it runs, whether it has been fished out, and what already stands in it — costs a little '
        || 'attention and marks nothing. No trap is set by asking, and none is checked.')
ON CONFLICT (intent_key) DO NOTHING;

DO $$
DECLARE n INT; e INT; d INT;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM activity_impact WHERE intent_key = 'JUDGE_FISHING_WATER')
    THEN RAISE EXCEPTION 'V523: JUDGE_FISHING_WATER has no activity_impact row'; END IF;
    SELECT COUNT(*) INTO n FROM activity_impact
     WHERE intent_key = 'JUDGE_FISHING_WATER' AND (footprint_kind IS NOT NULL OR footprint_amount <> 0 OR drifts);
    IF n <> 0 THEN RAISE EXCEPTION 'V523: a reading must not mark the ground'; END IF;
    SELECT labor_energy, duration_minutes INTO e, d FROM activity_impact WHERE intent_key = 'JUDGE_FISHING_WATER';
    IF e < 1 OR d < 1 THEN RAISE EXCEPTION 'V523: the reading costs nothing and takes no time'; END IF;
    -- The trap the reading may name as the Chronicle's own is the one placed_trap records as FISH_TRAP.
    SELECT COUNT(*) INTO n FROM pg_constraint WHERE conname = 'placed_trap_kind_check'
       AND pg_get_constraintdef(oid) LIKE '%FISH_TRAP%';
    IF n = 0 THEN RAISE EXCEPTION 'V523: placed_trap no longer records a FISH_TRAP kind'; END IF;
END $$;
