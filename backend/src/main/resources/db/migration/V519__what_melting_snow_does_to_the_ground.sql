-- #1127 — MELT_SNOW IS A NEW PROCEDURE, AND EVERY PROCEDURE OWES THE GROUND AN ANSWER.
--
-- ActivityImpactCardIntegrationTest asserts that the Intent enum and activity_impact are the same set, so a
-- new intent without a card fails the suite rather than quietly joining the other hundred and twenty-one:
-- "these procedures can be performed and nobody has said what they do to the ground they are done on".
-- That guard caught MELT_SNOW in shard 1 of the first CI run on this branch, which is the guard working.
--
-- The answer here is BOIL_WATER's, word for word, because it is the same act on a different feedstock: a
-- hearth already lit, doing the work it was lit for. The fire's own mark on the ground was taken when it was
-- built and is taken again while it burns; a second reckoning for the pot hung over it would count one
-- hearth twice. So the card marks nothing, and carries the sentence saying why -- which the table's own
-- CHECK requires of any card that marks nothing.
--
-- The discipline is COOKING, which is where BOIL_WATER's practice goes. Melting snow in a pot over a fire
-- and boiling water in one are the same hearth craft, and splitting them would make two half-skills out of
-- one. Twenty-five minutes rather than BOIL_WATER's twenty: snow has to become water before water can boil.

INSERT INTO activity_impact (intent_key, footprint_kind, footprint_amount, drifts, only_with_fire, notes,
                             labor_energy, labor_hygiene, capability_domain, duration_minutes, skill_key)
VALUES ('MELT_SNOW', NULL, 0, FALSE, FALSE,
        'A hearth already lit. Feeding, banking and putting out a fire tend a burn that is already there, '
     || 'and melting snow in a pot hung over it is that hearth doing its work -- the fire is the source, '
     || 'not the hand that keeps it going.',
        2, 0, 'FINE_MOTOR', 25, 'COOKING')
ON CONFLICT (intent_key) DO NOTHING;

DO $$
DECLARE carded BOOLEAN; trains TEXT;
BEGIN
    SELECT TRUE, skill_key INTO carded, trains FROM activity_impact WHERE intent_key = 'MELT_SNOW';
    IF NOT COALESCE(carded, FALSE) THEN
        RAISE EXCEPTION 'V519: melting snow can be performed and nobody has said what it does to the ground';
    END IF;
    IF trains IS DISTINCT FROM 'COOKING' THEN
        RAISE EXCEPTION 'V519: melting snow trains % rather than the hearth craft it is', trains;
    END IF;
END $$;
