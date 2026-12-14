-- #1134 slice 2 (EPIC #1131): a practised angler.
--
-- FISHING wires SUCCESS. The chance a cast, a set or a sweep takes a fish is decided by the water (what it holds,
-- how fished-out it is), the method actually used (bare hands, line, spear, net, trap or weir), the gear (hook,
-- sinker, float), the bait and the current. The angler's skill is the placement and presentation of all of that:
-- it is applied LAST, to the method's own odds, through the FISHING curve (0.25 of the headroom at mastery), and
-- never makes a take certain (no more than 90 in a hundred, the same ceiling the gear already respects). It finds
-- no fish the water does not hold and draws the same finite stock.
--
-- The chance fished at is what fishing_attempt records, so a failed attempt still logs the method and the odds
-- the skill gave it; the receipt records the skill's part.
UPDATE skill_performance_profile SET wired_metrics = ARRAY['TIME', 'ENERGY', 'SUCCESS']::VARCHAR(10)[]
 WHERE skill_key = 'FISHING';
