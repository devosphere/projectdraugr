-- #1171 — the card for nursing your own sickness.
--
-- Chronicle 60, gravely sick, said "treat my fever using any suitable medicinal supplies available in camp". The
-- classifier had no act for a sickness, so the AI reader named the nearest one it was offered: TREAT_WOUND bound a
-- strain and answered SUCCEEDED, and the fever stood at 96. TREAT_ILLNESS is its own act: the infusion in hand if
-- there is one, and an honest account of what is keeping the sickness fed.
--
-- EVERY NEW INTENT NEEDS A CARD. Sitting to sip a remedy and take stock of yourself is the body's own business,
-- like dressing a wound: no mark on the ground, light work, a few minutes, and practice in HEALING.

INSERT INTO activity_impact (intent_key, footprint_kind, footprint_amount, drifts, only_with_fire,
                             labor_energy, labor_hygiene, capability_domain, duration_minutes, skill_key, notes)
VALUES ('TREAT_ILLNESS', NULL, 0, FALSE, FALSE, 1, 0, 'FINE_MOTOR', 10, 'HEALING',
        'Nursing your own sickness: sipping a herbal infusion if one is carried, and taking stock of what is feeding '
        || 'the fever. No cure is pretended; a sickness is thrown off by being kept warm, dry, clean, fed, watered '
        || 'and rested with nothing feeding it. The body''s own business, and costs the ground nothing.')
ON CONFLICT (intent_key) DO NOTHING;

DO $$
DECLARE e INT; d INT; wound_e INT;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM activity_impact WHERE intent_key = 'TREAT_ILLNESS')
    THEN RAISE EXCEPTION 'V525: TREAT_ILLNESS has no activity_impact row'; END IF;
    SELECT labor_energy, duration_minutes INTO e, d FROM activity_impact WHERE intent_key = 'TREAT_ILLNESS';
    IF e < 1 OR d < 1 THEN RAISE EXCEPTION 'V525: nursing a sickness costs nothing and takes no time'; END IF;
    -- No heavier than dressing a wound: a sick body is not set to hard work by looking after itself.
    SELECT labor_energy INTO wound_e FROM activity_impact WHERE intent_key = 'TREAT_WOUND';
    IF wound_e IS NOT NULL AND e > wound_e THEN
        RAISE EXCEPTION 'V525: nursing a sickness (% energy) must not cost more than dressing a wound (%)', e, wound_e;
    END IF;
    IF EXISTS (SELECT 1 FROM activity_impact WHERE intent_key = 'TREAT_ILLNESS'
                AND (footprint_kind IS NOT NULL OR footprint_amount <> 0 OR drifts))
    THEN RAISE EXCEPTION 'V525: nursing a sickness leaves no mark on the ground'; END IF;
END $$;
