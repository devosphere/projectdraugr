-- =====================================================================================================
-- #1001 — A NET PACKS DOWN TO THE STRING IT IS MADE OF.
--
-- The woven fishing net was catalogued at 5000 ml, and Chronicle 56 kept hitting the direct-bulk limit
-- while trying to get food. 5000 ml is 28% of the 18,000 ml a Chronicle can carry, spent on 700 g of
-- knotted string — and in early survival the net IS the food supply, so the cost fell exactly where it
-- could do the most harm.
--
-- THE CATALOGUE ALREADY HELD THE ANSWER, and it is better than any estimate of fibre density:
--
--   PhysicalItemService.craftFishingNet consumes SIX fiber_cordage.
--   fiber_cordage is 110 g and 300 ml each.
--     inputs:  6 x 300 ml = 1800 ml,  6 x 110 g = 660 g
--     output:  5000 ml,                         700 g
--
-- The net claimed 2.8 TIMES THE BULK OF THE CORDAGE IT IS TIED FROM. Tying knots in string does not
-- inflate it. The mass was right all along (660 g in, 700 g out); only the volume was wrong, and it was
-- wrong because 5000 ml is the net SPREAD OUT — its working footprint in the water — recorded as though
-- that were how it rides in a pack. A net in a pack is a bundle.
--
-- So the volume becomes 1800 ml: no more than the material it is made of. This is the conservation rule
-- this project already enforces on mass in every recipe, applied to the one dimension that had no such
-- check. It is also the conservative reading — six loose coils bundled into a mesh would honestly pack
-- TIGHTER than six separate coils, and 1800 ml does not claim that. As a sanity check against the
-- physics: 700 g of dry bast fibre is about 480 ml of solid fibre, so 1800 ml is a packing fraction
-- near 27%, which is a loosely bundled net and not a suspiciously tight one.
--
-- WHY THE HOOP LANDING NET IS NOT TOUCHED, which #1001 asked for specifically. V71 catalogued the two
-- variants as "a full drag/gill fishing net (MESH ONLY) and a hoop landing net (MESH ON A BENT FRAME)",
-- and the frame is the whole difference: a rigid hoop sets a minimum footprint however the mesh is
-- folded. The arithmetic confirms the catalogue is already honest about it:
--
--   landing_net: 3 cordage + 2 dry_branch = 2700 ml in,  catalogued at 2600 ml
--
-- It already sits AT its own inputs. It needs no reduction, and giving it one would be inventing a
-- folded hoop. Left exactly as it is.
--
-- weir_net_panel (700 g, 4000 ml) is woven from TWO HAZEL RODS, not cordage — withies, not string, and
-- rigid once woven. Its volume is honest for the same reason the hoop's is. Also left alone.
--
-- NO CODE CHANGES, AND NO FOLD/UNFOLD STATES. #1001 offered both shapes and warned against making
-- players micromanage a fold for routine fishing. None is needed: a carried net is a folded net, which
-- is also how the catalogue already equips it (equipment_attachment puts fishing_net at BACK, CARRIED).
-- And there is exactly ONE reader of bulk — item_definition.unit_volume_ml — summed by PhysicalItemService
-- for the direct load and for container contents in the same way, and by ChroniclePhysiologyService for
-- the stomach. One number, so direct load, pack storage and the displayed volume all move together and
-- cannot disagree.
-- =====================================================================================================

UPDATE item_definition SET unit_volume_ml = 1800 WHERE item_key = 'fishing_net';

-- The number must be the net's own inputs, not a figure typed in by hand that happens to look reasonable.
-- If the recipe ever changes what it consumes, this guard is what makes the mismatch visible.
DO $$
DECLARE net_ml INT; cordage_ml INT; hoop_ml INT;
BEGIN
    SELECT unit_volume_ml INTO net_ml     FROM item_definition WHERE item_key = 'fishing_net';
    SELECT unit_volume_ml INTO cordage_ml FROM item_definition WHERE item_key = 'fiber_cordage';
    SELECT unit_volume_ml INTO hoop_ml    FROM item_definition WHERE item_key = 'landing_net';

    IF net_ml IS NULL OR cordage_ml IS NULL THEN
        RAISE EXCEPTION 'V485: the net or its cordage is missing from the catalogue';
    END IF;

    -- craftFishingNet consumes 6 fiber_cordage for the drag net.
    IF net_ml <> 6 * cordage_ml THEN
        RAISE EXCEPTION 'V485: the net packs to % ml but its six cordage are % ml — a net may not be bulkier than the string it is tied from', net_ml, 6 * cordage_ml;
    END IF;

    -- And the hoop net must NOT have been swept along with it.
    IF hoop_ml <> 2600 THEN
        RAISE EXCEPTION 'V485: the hoop landing net is framed on two branches and keeps its 2600 ml; found % ml', hoop_ml;
    END IF;
END $$;

COMMENT ON COLUMN item_definition.unit_volume_ml IS
    'Bulk as the thing is CARRIED, not as it is used. #1001: the woven fishing net held its spread-out
     working footprint (5000 ml) instead of its packed bundle, and a net is the one tool whose deployed
     size is nothing like its packed size. The single reader of carried bulk, for the direct load, for
     container contents and for the stomach.';
