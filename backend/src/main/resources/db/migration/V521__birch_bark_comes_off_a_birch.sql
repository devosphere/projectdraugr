-- V521: shed birch bark comes off a birch, not a hazel (#1153).
--
-- V116 gave the hazel six bare-hand drops, and one of them was birch_bark_shed. A hazel grows no birch bark. Two
-- readers then said so out loud: `pick the hazel` took it because it sorted first (fixed in code, #37), and the
-- winter refusal for hazelnuts still read it off the top of the list -- "What it carries now is shed birch bark".
--
-- The drop belongs to the birch. Bark curls off a birch's trunk and lies at its foot, and gathering it is a bare-hand
-- act, so the row carries no tool_condition: the AXE_CLASS on the birch's other drop is for its log, which is
-- felling. The hazel keeps its own bark (loose_bark_strip, V116), its rods, its twigs and its leaf litter.
--
-- Moved, not dropped: birch_bark_shed feeds flatten_bark and fire-lighting (V116, V316), so it must stay obtainable.
-- The birch grows on TEMPERATE_FOREST and HIGHLAND, the same ground as the hazel it is taken from.

INSERT INTO flora_drop (flora_key, item_key, yield_min, yield_max, season, tool_condition)
SELECT 'birch', 'birch_bark_shed', 1, 2, NULL, NULL
WHERE NOT EXISTS (SELECT 1 FROM flora_drop WHERE flora_key='birch' AND item_key='birch_bark_shed');

DELETE FROM flora_drop WHERE flora_key='hazel' AND item_key='birch_bark_shed';

UPDATE item_source SET detail = 'gather curls of bark shed at the foot of a birch, by hand'
 WHERE item_key='birch_bark_shed' AND source_kind='FLORA_DROP';

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM flora_drop WHERE flora_key='hazel' AND item_key LIKE 'birch%') THEN
    RAISE EXCEPTION 'V521: a hazel still yields birch';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM flora_drop WHERE flora_key='birch' AND item_key='birch_bark_shed' AND tool_condition IS NULL) THEN
    RAISE EXCEPTION 'V521: shed birch bark has no bare-hand source';
  END IF;
END $$;
