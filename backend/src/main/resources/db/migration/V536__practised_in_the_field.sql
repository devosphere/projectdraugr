-- #1134 slice 1 (EPIC #1131): practice reaches the time and effort of work in the field.
--
-- Fishing, hunting, tracking and husbandry each own active acts with a card span and an exertion rate
-- (activity_impact): casting and working a line, setting and walking a trapline, stalking, reading sign,
-- feeding, grooming and handling stock. #1133's one place where an act's span and exertion are decided
-- (ChronicleActionService, read before the act's own practice is credited, and never on a span the player
-- stated or an act in a local zone) applies to any skill whose TIME and ENERGY are wired. This wires them.
--
-- What it does NOT touch, so nothing is counted twice:
--   - the hunt's chance in the fight, which #954 already lifts by weapon, hunting and tracking competence
--     (the `trained` term of the tactic); that stays the hunt's SUCCESS, to be audited in a later slice;
--   - passive time: a set trap, a weir or a line left out fishes by the clock it is left for, and the herd
--     grows, breeds and ages by its own days. Only the card's ACTIVE span is shortened.
-- No profile becomes WIRED: each still bounds a SUCCESS (and three a WASTE) that is not wired yet.
UPDATE skill_performance_profile SET wired_metrics = ARRAY['TIME', 'ENERGY']::VARCHAR(10)[]
 WHERE skill_key IN ('FISHING', 'HUNTING', 'TRACKING', 'HUSBANDRY');

DO $$
DECLARE n INT;
BEGIN
    SELECT COUNT(*) INTO n FROM skill_performance_profile
     WHERE skill_key IN ('FISHING', 'HUNTING', 'TRACKING', 'HUSBANDRY')
       AND wired_metrics = ARRAY['TIME', 'ENERGY']::VARCHAR(10)[] AND status = 'PENDING';
    IF n <> 4 THEN
        RAISE EXCEPTION 'V536 expected the four field skills to wire TIME and ENERGY and stay PENDING, found %', n;
    END IF;
END $$;
