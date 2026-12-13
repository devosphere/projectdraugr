-- #1163 — the card for letting a catch go.
--
-- Chronicle 60 said "Release the harpy from the snare without harming it" and it reached SNARE: a new set was
-- described, twenty-five minutes were charged, and the harpy stayed in the trap. RELEASE_CATCH is its own act —
-- the opposite of snaring, and not emptying either, which takes the catch into the pack.
--
-- EVERY NEW INTENT NEEDS A CARD. Opening a cage or working a bird out of a net is careful handwork of a few
-- minutes, lighter than emptying a set (EMPTY_TRAP, V494), and it leaves no mark on the ground. Where the catch
-- is dead in a snare or under a deadfall, nothing is done and the act is a look and a word.

INSERT INTO activity_impact (intent_key, footprint_kind, footprint_amount, drifts, only_with_fire,
                             labor_energy, labor_hygiene, capability_domain, duration_minutes, skill_key, notes)
VALUES ('RELEASE_CATCH', NULL, 0, FALSE, FALSE, 2, 1, 'AIM', 8, 'HUNTING',
        'Letting a live catch go: opening the cage, laying a way out of the pit, tipping the fish trap into the '
        || 'shallows, or working a creature out of the mesh. Careful handwork of a few minutes. Nothing is taken '
        || 'and nothing is set; a snare or deadfall holds its catch dead, and that is said rather than done.')
ON CONFLICT (intent_key) DO NOTHING;

DO $$
DECLARE e INT; d INT; empty_d INT;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM activity_impact WHERE intent_key = 'RELEASE_CATCH')
    THEN RAISE EXCEPTION 'V524: RELEASE_CATCH has no activity_impact row'; END IF;
    SELECT labor_energy, duration_minutes INTO e, d FROM activity_impact WHERE intent_key = 'RELEASE_CATCH';
    IF e < 1 OR d < 1 THEN RAISE EXCEPTION 'V524: letting a catch go costs nothing and takes no time'; END IF;
    -- Lighter than the act it is the opposite of, and than emptying, which carries the catch away as well.
    SELECT duration_minutes INTO empty_d FROM activity_impact WHERE intent_key = 'EMPTY_TRAP';
    IF empty_d IS NOT NULL AND d > empty_d THEN
        RAISE EXCEPTION 'V524: letting a catch go (% min) must not take longer than emptying the set (% min)', d, empty_d;
    END IF;
    IF EXISTS (SELECT 1 FROM activity_impact WHERE intent_key = 'RELEASE_CATCH'
                AND (footprint_kind IS NOT NULL OR footprint_amount <> 0 OR drifts))
    THEN RAISE EXCEPTION 'V524: letting a catch go leaves no mark on the ground'; END IF;
END $$;
